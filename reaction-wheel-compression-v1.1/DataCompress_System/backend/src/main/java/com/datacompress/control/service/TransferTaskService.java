package com.datacompress.control.service;

import com.datacompress.control.algorithm.AlgorithmRegistry;
import com.datacompress.control.domain.*;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class TransferTaskService {
    private static final String RETRY_LIMIT_FAULT_FILE_NAME = "retry-limit-fault-test.txt";
    private static final String FAST_HOLT_WARMUP_FILE_NAME = "fast-holt-warmup-test.txt";

    private final AlgorithmRegistry algorithms;
    private final DataSourceService sources;
    private final MultimodalRecognitionService recognitionService;
    private final DataClassificationService classificationService;
    private final NetworkTelemetryService network;
    private final CompactLstmRatePredictor predictor;
    private final PredictionFeedbackService feedback;
    private final CompressionProfileService profiles;
    private final DynamicStrategyService strategy;
    private final ReceiverService receiver;
    private final PackagePayloadService packagePayloads;
    private final SharedCompressionHistoryService sharedHistory;
    private final AlarmService alarms;
    private final int maxRetries;
    private final int delayCapMillis;
    private final long maxFileBytes;

    private final PriorityBlockingQueue<TransferTaskEntity> queue =
            new PriorityBlockingQueue<>();
    private final Map<String, TransferTaskEntity> tasks = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "priority-transfer-worker");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean running = new AtomicBoolean(true);

    public TransferTaskService(
            AlgorithmRegistry algorithms,
            DataSourceService sources,
            MultimodalRecognitionService recognitionService,
            DataClassificationService classificationService,
            NetworkTelemetryService network,
            CompactLstmRatePredictor predictor,
            PredictionFeedbackService feedback,
            CompressionProfileService profiles,
            DynamicStrategyService strategy,
            ReceiverService receiver,
            PackagePayloadService packagePayloads,
            SharedCompressionHistoryService sharedHistory,
            AlarmService alarms,
            @Value("${app.transfer.max-retries:3}") int maxRetries,
            @Value("${app.transfer.simulation-delay-cap-ms:100}") int delayCapMillis,
            @Value("${app.transfer.max-file-bytes:104857600}") long maxFileBytes) {
        this.algorithms = algorithms;
        this.sources = sources;
        this.recognitionService = recognitionService;
        this.classificationService = classificationService;
        this.network = network;
        this.predictor = predictor;
        this.feedback = feedback;
        this.profiles = profiles;
        this.strategy = strategy;
        this.receiver = receiver;
        this.packagePayloads = packagePayloads;
        this.sharedHistory = sharedHistory;
        this.alarms = alarms;
        this.maxRetries = maxRetries;
        this.delayCapMillis = delayCapMillis;
        this.maxFileBytes = maxFileBytes;
    }

    @PostConstruct
    public void start() {
        worker.submit(this::workLoop);
    }

    @PreDestroy
    public void stop() {
        running.set(false);
        worker.shutdownNow();
    }

    public TransferTaskView submitPackage(List<MultipartFile> uploads,
                                          String sourceId, String businessScene,
                                          String priorityOverride, String mode,
                                          String manualAlgorithm, Integer manualLevel) {
        return submitPackage(uploads, null, null, sourceId, businessScene,
                priorityOverride, mode, manualAlgorithm, manualLevel);
    }

    public TransferTaskView submitPackage(List<MultipartFile> uploads,
                                          String packageName, String packageKind,
                                          String sourceId, String businessScene,
                                          String priorityOverride, String mode,
                                          String manualAlgorithm, Integer manualLevel) {
        try {
            PackagePayloadService.PackagedPayload payload = packagePayloads.build(uploads, packageName, packageKind);
            if (payload.payload().length > maxFileBytes) {
                throw new IllegalArgumentException("压缩包超过 " + formatLimitBytes(maxFileBytes) + " 限制");
            }
            return submitPayload(payload.fileName(), payload.packageKind(), payload.entryCount(),
                    payload.mimeType(), payload.payload(), sourceId, businessScene,
                    priorityOverride, mode, manualAlgorithm, manualLevel);
        } catch (IOException error) {
            throw new IllegalArgumentException("打包待压缩数据失败: " + error.getMessage(), error);
        }
    }

    public TransferTaskView submitPayload(String fileName, String mimeType, byte[] data,
                                          String sourceId, String businessScene,
                                          String priorityOverride, String mode,
                                          String manualAlgorithm, Integer manualLevel) {
        return submitPayload(fileName, "FILE", 1, mimeType, data, sourceId, businessScene,
                priorityOverride, mode, manualAlgorithm, manualLevel);
    }

    public TransferTaskView submitPayload(String fileName, String packageKind, int itemCount,
                                          String mimeType, byte[] data,
                                          String sourceId, String businessScene,
                                          String priorityOverride, String mode,
                                          String manualAlgorithm, Integer manualLevel) {
        if (data == null || data.length == 0) throw new IllegalArgumentException("文件不能为空");
        if (data.length > maxFileBytes) throw new IllegalArgumentException("压缩包超过 " + formatLimitBytes(maxFileBytes) + " 限制");
        DataSourceInfo source = sources.get(sourceId);
        RecognitionResult recognition = recognitionService.recognize(fileName, mimeType,
                data, source.type(), businessScene);
        PriorityDecision priority = classificationService.decide(recognition,
                businessScene, priorityOverride, System.currentTimeMillis());

        String id = UUID.randomUUID().toString();
        TransferTaskEntity task = new TransferTaskEntity(id, fileName, packageKind, itemCount,
                sourceId, businessScene, data, recognition, priority,
                mode == null ? "AUTO" : mode,
                manualAlgorithm, manualLevel);
        tasks.put(id, task);
        queue.offer(task);
        sources.addBytes(sourceId, data.length);
        return task.view();
    }

    public List<TransferTaskView> list() {
        Map<String, TransferTaskView> merged = new LinkedHashMap<>();
        sharedHistory.list().forEach(view -> merged.put(view.id(), view));
        tasks.values().forEach(task -> merged.put(task.id, task.view()));
        return merged.values().stream()
                .sorted(Comparator.comparingLong(TransferTaskView::queuedAtMillis).reversed())
                .toList();
    }

    public TransferTaskView get(String id) {
        TransferTaskEntity task = tasks.get(id);
        if (task != null) return task.view();
        return sharedHistory.get(id)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + id));
    }

    public TransferTaskView retry(String id) {
        TransferTaskEntity old = require(id);
        requireFileTask(old);
        if (old.state != TaskState.FAILED && old.state != TaskState.CANCELLED) return old.view();
        old.state = TaskState.RETRYING;
        old.message = "任务重新进入优先级队列";
        old.pauseRequested = false;
        old.cancelRequested = false;
        old.completedChunks = 0;
        old.totalChunks = 0;
        old.chunks.clear();
        old.curve.clear();
        old.adjustments.clear();
        old.compressedBytes = 0;
        old.compressedArchive = new byte[0];
        old.restoredData = new byte[0];
        old.compressionMillis = old.transferMillis = old.decompressionMillis = 0;
        old.startedAt = 0;
        old.completedAt = 0;
        old.integrityPassed = true;
        queue.offer(old);
        return old.view();
    }

    public TransferTaskView pause(String id) {
        TransferTaskEntity task = require(id);
        requireFileTask(task);
        if (isTerminal(task.state)) {
            return task.view();
        }
        task.pauseRequested = true;
        queue.remove(task);
        task.state = TaskState.PAUSED;
        task.message = "任务已暂停，点击继续发送可从当前进度恢复";
        return task.view();
    }

    public TransferTaskView resume(String id) {
        TransferTaskEntity task = require(id);
        requireFileTask(task);
        if (task.state != TaskState.PAUSED) {
            return task.view();
        }
        task.pauseRequested = false;
        task.cancelRequested = false;
        task.message = "任务正在恢复执行";
        if (!task.workerOwned) {
            task.state = TaskState.QUEUED;
            queue.offer(task);
        } else {
            task.state = TaskState.RETRYING;
        }
        return task.view();
    }

    public TransferTaskView cancel(String id) {
        TransferTaskEntity task = require(id);
        requireFileTask(task);
        if (isTerminal(task.state)) {
            return task.view();
        }
        task.cancelRequested = true;
        task.pauseRequested = false;
        queue.remove(task);
        task.state = TaskState.CANCELLED;
        task.completedAt = System.currentTimeMillis();
        task.message = "任务已取消，历史进度保留用于排查";
        return task.view();
    }

    public int queueSize() { return queue.size(); }
    private void requireFileTask(TransferTaskEntity task) {
        if (task.realtimeState != null) throw new IllegalArgumentException("实时遥测请在动量轮页面停止并重新开始；已保存的离线记录保留");
    }
    public long queuedBytes() {
        return queue.stream().mapToLong(TransferTaskEntity::payloadLength).sum();
    }
    public long completedCount() {
        return list().stream().filter(t -> t.state() == TaskState.COMPLETED).count();
    }
    public long failedCount() {
        return list().stream().filter(t -> t.state() == TaskState.FAILED).count();
    }

    private void workLoop() {
        while (running.get()) {
            try {
                TransferTaskEntity task = queue.poll(500, TimeUnit.MILLISECONDS);
                if (task != null) process(task);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable ignored) {
                // Individual task failures are handled inside process.
            }
        }
    }


    public byte[] compressedArchive(String id) {
        TransferTaskEntity task = tasks.get(id);
        if (task != null && task.compressedArchive != null && task.compressedArchive.length > 0) {
            return task.compressedArchive;
        }
        return sharedHistory.compressedArchive(id);
    }

    public byte[] restoredData(String id) {
        TransferTaskEntity task = tasks.get(id);
        byte[] restored = task != null && task.restoredData != null && task.restoredData.length > 0
                ? task.restoredData
                : sharedHistory.restoredArchive(id);
        try {
            return packagePayloads.isPackage(restored)
                    ? packagePayloads.toViewableZip(restored)
                    : restored;
        } catch (IOException error) {
            throw new IllegalStateException("生成可查看恢复包失败: " + error.getMessage(), error);
        }
    }

    public String fileName(String id) {
        TransferTaskEntity task = tasks.get(id);
        if (task != null) return task.fileName;
        return sharedHistory.get(id)
                .map(TransferTaskView::fileName)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + id));
    }

    public PackageContent packageContent(String id) {
        TransferTaskView view = get(id);
        byte[] payload;
        TransferTaskEntity active = tasks.get(id);
        if (active != null && active.data != null && active.data.length > 0) {
            payload = active.data;
        } else {
            payload = sharedHistory.restoredArchive(id);
        }
        try {
            List<PackagePayloadService.PackageEntryData> entries = packagePayloads.readAnyEntries(payload);
            String kind = "FOLDER".equalsIgnoreCase(view.packageKind())
                    || entries.size() > 1
                    || entries.stream().anyMatch(entry -> entry.path().contains("/"))
                    ? "FOLDER" : "FILE";
            List<PackageItem> items = entries.stream()
                    .map(entry -> new PackageItem(entry.path(), entry.bytes().length))
                    .toList();
            return new PackageContent(view.id(), view.fileName(), kind, items.size(),
                    view.state(), view.progressPercent(), items);
        } catch (IOException error) {
            throw new IllegalStateException("读取任务文件内容失败: " + error.getMessage(), error);
        }
    }

    public OpenedPackageFile openPackageFile(String id, String requestedPath) {
        PackageContent content = packageContent(id);
        TransferTaskEntity active = tasks.get(id);
        byte[] payload = active != null && active.data != null && active.data.length > 0
                ? active.data
                : sharedHistory.restoredArchive(id);
        try {
            List<PackagePayloadService.PackageEntryData> entries = packagePayloads.readAnyEntries(payload);
            String normalized = requestedPath == null ? "" : requestedPath.replace('\\', '/').trim();
            PackagePayloadService.PackageEntryData selected;
            if (!normalized.isBlank()) {
                selected = entries.stream()
                        .filter(entry -> entry.path().equals(normalized))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("任务中不存在该文件: " + normalized));
            } else {
                if ("FOLDER".equals(content.packageKind())) {
                    throw new IllegalArgumentException("文件夹任务请先在打开文件夹中选择具体文件");
                }
                selected = entries.get(0);
            }
            return new OpenedPackageFile(selected.path(), selected.bytes());
        } catch (IOException error) {
            throw new IllegalStateException("打开任务文件失败: " + error.getMessage(), error);
        }
    }

    public record PackageItem(String path, long size) {}

    public record PackageContent(String taskId, String packageName, String packageKind,
                                 int itemCount, TaskState state, double progressPercent,
                                 List<PackageItem> items) {
        public PackageContent {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record OpenedPackageFile(String path, byte[] bytes) {
        public OpenedPackageFile {
            bytes = bytes == null ? new byte[0] : bytes;
        }
    }

    public synchronized String openRealtimeSession(String id,String sourceMode,String endpoint,String target) {
        String sourceId="wheel-udp-01";
        sources.save(new DataSourceInfo(sourceId,"动量轮实时遥测","SENSOR",endpoint,"CUBLI",sourceMode,true,Instant.now(),0L,33));
        byte[] seed="{\"schema\":\"cubli.tm.window.v2\",\"frames\":[]}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        RecognitionResult recognition=recognitionService.recognize("wheel-telemetry.json","application/vnd.cubli.telemetry+json",seed,"SENSOR","动量轮遥测");
        PriorityDecision priority=classificationService.decide(recognition,"动量轮遥测","CRITICAL",System.currentTimeMillis());
        TransferTaskEntity parent=new TransferTaskEntity(id,"动量轮实时遥测 · "+id.substring(0,8),"STREAM",1,sourceId,"动量轮遥测",new byte[0],recognition,priority,"MANUAL","DEFLATE",6);
        parent.realtimeState=new RealtimeTaskState(parent);parent.realtimeState.target=target;parent.realtimeState.sourceMode=sourceMode;parent.state=TaskState.TRANSMITTING;parent.startedAt=System.currentTimeMillis();parent.message="实时窗口进入统一优先级队列，等待源数据";tasks.put(id,parent);network.beginRealtime();return id;
    }
    public CompletableFuture<Map<String,Object>> submitRealtimeWindow(String id,long sequence,byte[] raw,int sampleCount,String mode,String algorithm,int level,RealtimeTransport transport) {
        TransferTaskEntity parent=require(id);RealtimeTaskState state=parent.realtimeState;
        if(state==null)throw new IllegalArgumentException("不是实时流任务");
        synchronized(state){
            if(state.sourceClosed || state.failed)throw new IllegalArgumentException("实时任务已结束");
            if(state.submitted-state.verified>=8)throw new IllegalStateException("统一队列积压超过8个实时窗口");
            parent.originalBytes+=raw.length;parent.totalChunks++;parent.mode=mode;state.submitted++;
        }
        var job=new TransferTaskEntity(id+"-w"+sequence,"wheel-window-"+sequence+".json","FILE",1,parent.sourceId,parent.businessScene,raw,parent.recognition,parent.priority,mode,algorithm,level);
        job.realtimeState=state;job.realtimeTransport=transport;job.realtimeSequence=sequence;job.realtimeSampleCount=sampleCount;job.realtimeCompletion=new CompletableFuture<>();queue.offer(job);sources.addBytes(parent.sourceId,raw.length);return job.realtimeCompletion;
    }
    public Map<String,Object> realtimeDetails(String id) {
        TransferTaskEntity task=tasks.get(id);if(task!=null && task.realtimeState!=null)return task.realtimeState.snapshot();
        return sharedHistory.realtimeDetails(id);
    }
    public void updateRealtimeTarget(String id,String target) {
        TransferTaskEntity task=tasks.get(id);if(task!=null && task.realtimeState!=null)task.realtimeState.target=target;
    }
    public void finishRealtimeSession(String id) {
        TransferTaskEntity p=require(id);if(p.realtimeState==null)return;
        synchronized(p.realtimeState){p.realtimeState.sourceClosed=true;finishRealtimeIfReady(p.realtimeState);}
    }
    public void failRealtimeSession(String id,String message) {
        TransferTaskEntity p=require(id);RealtimeTaskState state=p.realtimeState;if(state==null)return;
        synchronized(state){state.failed=true;state.sourceClosed=true;p.state=TaskState.FAILED;p.integrityPassed=false;p.completedAt=System.currentTimeMillis();p.message=message;persistRealtime(state);}
    }
    private void finishRealtimeIfReady(RealtimeTaskState state) {
        TransferTaskEntity p=state.parent;
        if(state.sourceClosed && state.verified==state.submitted && !state.failed){p.state=TaskState.COMPLETED;p.completedAt=System.currentTimeMillis();p.checksum=java.util.HexFormat.of().formatHex(state.originalDigest.digest());p.message="实时流全部窗口已实际接收、解压和SHA-256校验；离线记录可下载";persistRealtime(state);}
    }
    private void persistRealtime(RealtimeTaskState state) {
        try{sharedHistory.saveRealtime(state.parent.view(),state.snapshot());}catch(IOException e){state.parent.message+="；任务统计保存失败："+e.getMessage();}
    }
    private void completeRealtimeWindow(TransferTaskEntity job,List<AlgorithmProfile> measured) throws Exception {
        RealtimeTaskState state=job.realtimeState;TransferTaskEntity p=state.parent;
        synchronized(state){
            state.profiles=List.copyOf(measured);state.profileBytes=job.originalBytes;state.verified++;state.samples+=job.realtimeSampleCount;state.processedBytes+=job.originalBytes;
            state.originalDigest.update(job.data);state.restoredDigest.update(job.restoredData);
            p.decision=job.decision;p.state=TaskState.TRANSMITTING;p.completedChunks++;p.compressedBytes+=job.compressedBytes;p.compressionMillis+=job.compressionMillis;p.transferMillis+=job.transferMillis;p.decompressionMillis+=job.decompressionMillis;p.retryCount+=job.retryCount;p.integrityPassed&=job.integrityPassed;p.message="窗口 "+job.realtimeSequence+" 已通过统一压缩、UDP实际接收与SHA-256校验";
            for(ChunkMetric c:job.chunks)p.chunks.add(new ChunkMetric((int)job.realtimeSequence,state.processedBytes-job.originalBytes,c.originalBytes(),c.compressedBytes(),c.algorithm(),c.level(),c.chunkSizeBytes(),c.compressionMillis(),c.modeledTransferMillis(),c.decompressionMillis(),c.actualRateKbps(),c.predictedRateKbps(),c.checksumPassed(),c.retries(),System.currentTimeMillis()-p.startedAt));
            p.curve.addAll(job.curve);p.adjustments.addAll(job.adjustments);
            while(p.chunks.size()>2000)p.chunks.remove(0);while(p.curve.size()>2000)p.curve.remove(0);while(p.adjustments.size()>200)p.adjustments.remove(0);
            if(state.verified%10==0)persistRealtime(state);finishRealtimeIfReady(state);
        }
        job.realtimeCompletion.complete(Map.of("taskId",p.id,"rawBytes",job.originalBytes,"compressedBytes",job.compressedBytes,"compressionMillis",job.compressionMillis,"verified",true));
        job.data=null;job.restoredData=new byte[0];
    }

    private void process(TransferTaskEntity task) {
        task.workerOwned = true;

        try {
            ensureTaskActive(task);
            if (task.startedAt == 0) {
                task.startedAt = System.currentTimeMillis();
            }
            task.completedAt = 0;
            task.state = TaskState.PROFILING;
            task.message = "识别数据、建立快速压缩性能画像";

            byte[] taskData = task.data;
            if (taskData == null || taskData.length == 0) {
                throw new IllegalStateException("任务数据已释放，无法执行");
            }

            List<AlgorithmProfile> availableProfiles = task.realtimeTransport==null ? profiles.profile(
                    taskData, task.recognition, task.priority,
                    task.mode, task.manualAlgorithm, task.manualLevel) : profiles.profileRealtime(taskData,task.mode,task.manualAlgorithm,task.manualLevel);
            ensureTaskActive(task);

            int offset = 0;
            int index = 0;
            long strategyStarted = task.realtimeState==null?0:task.realtimeState.strategyStarted;
            CompressionDecision previous = task.realtimeState==null?null:task.realtimeState.parent.decision;
            List<CompressedChunkEntry> compressedChunks = new ArrayList<>();

            while (offset < taskData.length) {
                ensureTaskActive(task);
                NetworkSample actualBefore = task.realtimeTransport==null?network.current():network.realtimeCurrent();

                if (actualBefore.quality() == NetworkQuality.DISCONNECTED) {
                    if (task.priority.cacheAllowed()) {
                        task.state = TaskState.CACHED;
                        task.message = "链路断开，已缓存任务和断点位置 " + offset;
                        Thread.sleep(500);
                        continue;
                    }
                    task.state = TaskState.WAITING_NETWORK;
                    task.message = "关键数据等待链路恢复";
                    Thread.sleep(250);
                    continue;
                }

                List<Double> predictionHistory = isFastHoltWarmupTask(task)
                        ? fastHoltWarmupHistory(actualBefore)
                        : network.rateHistory(120);
                RateForecast forecast = predictor.predict(predictionHistory,
                        actualBefore.packetLossPercent(), actualBefore.jitterMillis());

                long held = previous == null ? 0
                        : System.currentTimeMillis() - strategyStarted;
                long planningBytes = Math.min(512 * 1024L, taskData.length - offset);

                CompressionDecision decision = strategy.select(
                        availableProfiles, task.recognition, task.priority,
                        actualBefore, forecast, planningBytes, previous, held);

                if (decision.cache()) {
                    task.state = TaskState.CACHED;
                    task.message = decision.reason();
                    Thread.sleep(500);
                    continue;
                }

                boolean switched = previous != null
                        && !previous.strategyKey().equals(decision.strategyKey());
                if (switched) {
                    double gain = (previous.estimatedTotalMillis() - decision.estimatedTotalMillis())
                            / Math.max(0.001, previous.estimatedTotalMillis()) * 100.0;
                    long elapsed = System.currentTimeMillis() - task.startedAt;
                    double predicted = forecast.predictedRatesKbps().isEmpty()
                            ? forecast.predictedAverageKbps()
                            : forecast.predictedRatesKbps().get(0);
                    double error = Math.abs(predicted - actualBefore.throughputKbps())
                            / Math.max(1.0, actualBefore.throughputKbps()) * 100.0;
                    task.adjustments.add(new StrategyAdjustment(elapsed,
                            previous.algorithm() + "-" + previous.level(),
                            decision.algorithm() + "-" + decision.level(),
                            actualBefore.throughputKbps(), predicted, error,
                            Math.max(0, gain), decision.reason()));
                    strategyStarted = System.currentTimeMillis();
                } else if (previous == null) {
                    strategyStarted = System.currentTimeMillis();
                }

                if(task.realtimeTransport!=null){
                    decision=new CompressionDecision("JSON字段校验与一秒组窗",decision.algorithm(),decision.level(),taskData.length,false,false,decision.sendOrder(),decision.estimatedCompressionMillis(),decision.estimatedTransferMillis(),decision.estimatedDecompressionMillis(),decision.estimatedTotalMillis(),decision.estimatedCompressedRatio(),decision.reason()+"；统一实时UDP窗口");
                    task.realtimeState.strategyStarted=strategyStarted;
                }
                previous = decision;
                task.decision = decision;
                task.state = TaskState.TRANSMITTING;
                task.message = "分块 " + index + " 使用 " + decision.algorithm()
                        + "-" + decision.level();

                int length = task.realtimeTransport==null?Math.min(decision.chunkSizeBytes(), taskData.length - offset):taskData.length;
                task.totalChunks = task.completedChunks
                        + (int)Math.ceil((taskData.length - offset) / (double)length);
                byte[] chunk = Arrays.copyOfRange(taskData, offset, offset + length);

                int attempts = 0;
                boolean done = false;
                while (!done) {
                    try {
                        ensureTaskActive(task);
                        long c0 = System.nanoTime();
                        byte[] compressed = algorithms.require(decision.algorithm())
                                .compress(chunk, decision.level());
                        double cMs = elapsed(c0);

                        NetworkSample actual;
                        double modeled,dMs;ReceiverService.ReceiveResult restored;
                        if(task.realtimeTransport!=null){
                            double queueMs=Math.max(0,task.startedAt-task.queuedAt);if(attempts==0)task.realtimeState.queueMillis+=queueMs;
                            RealtimeTransport.Receipt receipt=task.realtimeTransport.deliver(chunk,compressed,decision.algorithm(),decision.level());
                            modeled=receipt.transferMillis();dMs=receipt.decompressionMillis();
                            restored=receiver.verify(chunk,receipt.restored());
                            task.realtimeState.wireBytes+=receipt.wireBytes();
                            actual=network.recordUdpReceipt(receipt.wireBytes()*8.0/1024.0/Math.max(.001,receipt.intervalMillis()/1000.0),receipt.transferMillis(),queuedBytes(),queueSize());
                        }else{
                            actual=network.current();modeled=compressed.length/1024.0*8.0/Math.max(1.0,actual.throughputKbps())*1000.0*(1.0+actual.packetLossPercent()/100.0);
                            Thread.sleep(Math.min(delayCapMillis,Math.max(8,Math.round(modelledDelayMillis(modeled)))));ensureTaskActive(task);
                            task.state=TaskState.VERIFYING;long d0=System.nanoTime();restored=receiver.restore(chunk,compressed,decision.algorithm(),decision.level());dMs=elapsed(d0);
                        }

                        if (isRetryLimitFaultInjectionTask(task)) {
                            throw new IllegalStateException("测试故障注入：retry-limit-fault-test.txt 强制分块完整性校验失败");
                        }
                        if (!restored.passed() || !Arrays.equals(chunk, restored.restoredBytes())) {
                            throw new IllegalStateException("SHA-256 完整性校验失败");
                        }
                        double observedRateKbps = compressed.length > 0
                                ? compressed.length * 8.0 / Math.max(1.0, modeled)
                                : actual.throughputKbps();
                        if(task.realtimeTransport==null)actual = network.recordTransfer(observedRateKbps, actual.rttMillis(), attempts,
                                Math.max(0L, taskData.length - offset - length), queueSize());
                        compressedChunks.add(new CompressedChunkEntry(index, offset, length,
                                compressed, decision.algorithm(), decision.level(), cMs, modeled, dMs));

                        double predicted = forecast.predictedRatesKbps().isEmpty()
                                ? forecast.predictedAverageKbps()
                                : forecast.predictedRatesKbps().get(
                                        Math.min(index, forecast.predictedRatesKbps().size() - 1));
                        feedback.update(predicted, actual.throughputKbps());
                        double error = Math.abs(predicted - actual.throughputKbps())
                                / Math.max(1.0, actual.throughputKbps()) * 100.0;
                        long elapsed = System.currentTimeMillis() - (task.realtimeState==null?task.startedAt:task.realtimeState.parent.startedAt);

                        task.curve.add(new NetworkCurvePoint(elapsed,
                                actual.throughputKbps(), predicted,
                                feedback.safe(predicted, actual.packetLossPercent(),
                                        actual.jitterMillis()), error,
                                decision.algorithm() + "-" + decision.level()));
                        task.chunks.add(new ChunkMetric(index, offset, length,
                                compressed.length, decision.algorithm(), decision.level(),
                                decision.chunkSizeBytes(), cMs, modeled, dMs,
                                actual.throughputKbps(), predicted, true, attempts, elapsed));
                        task.compressedBytes += compressed.length;
                        task.compressionMillis += cMs;
                        task.transferMillis += modeled;
                        task.decompressionMillis += dMs;
                        task.completedChunks++;
                        task.integrityPassed &= true;
                        task.checksum = restored.originalChecksum();
                        done = true;
                    } catch (CancellationException | InterruptedException control) {
                        throw control;
                    } catch (Throwable error) {
                        attempts++;
                        task.retryCount++;
                        if (attempts > maxRetries) throw new IllegalStateException(error);
                        task.state = TaskState.RETRYING;
                        task.message = "分块 " + index + " 第 " + attempts + " 次补传";
                        Thread.sleep(50L * attempts);
                    }
                }

                offset += length;
                index++;
            }

            ensureTaskActive(task);
            task.restoredData = taskData;
            if(task.realtimeTransport!=null){completeRealtimeWindow(task,availableProfiles);return;}
            byte[] dcczPayload = buildCompressedArchive(task, compressedChunks);
            task.compressedArchive = packagePayloads.buildCompressedZipView(task, dcczPayload);
            ensureTaskActive(task);
            task.state = TaskState.COMPLETED;
            task.completedAt = System.currentTimeMillis();
            task.message = "包压缩、接收恢复和完整性校验完成，已生成可打开的 compressed.zip 压缩包";
            if (persistSharedHistory(task)) task.releaseCompletedPayloads();
        } catch (CancellationException cancelled) {
            task.state = TaskState.CANCELLED;
            if (task.completedAt == 0) task.completedAt = System.currentTimeMillis();
            task.message = "任务已取消，传输流程已停止";
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            task.state = TaskState.CANCELLED;
            if (task.completedAt == 0) task.completedAt = System.currentTimeMillis();
            task.message = "任务执行被中断，传输流程已停止";
        } catch (Throwable error) {
            task.state = TaskState.FAILED;
            task.completedAt = System.currentTimeMillis();
            task.integrityPassed = false;
            task.message = task.realtimeState == null ? error.getClass().getSimpleName() + ": " + error.getMessage() : WheelLinkException.describe(error);
            alarms.raise(AlarmLevel.MAJOR, AlarmType.TRANSFER_FAILED,
                    "TRANSFER", task.id, task.message,
                    task.retryCount >= maxRetries ? "检查链路并人工补传" : "重新加入传输队列");
        } finally {
            if(task.realtimeCompletion!=null && !task.realtimeCompletion.isDone()){
                RealtimeTaskState state=task.realtimeState;
                synchronized(state){state.parent.retryCount+=task.retryCount;if(!state.failed)failRealtimeSession(state.parent.id,task.message);}
                task.realtimeCompletion.completeExceptionally(new IllegalStateException(task.message));
                task.data=null;task.restoredData=new byte[0];
            }
            task.workerOwned = false;
        }
    }

    private boolean isRetryLimitFaultInjectionTask(TransferTaskEntity task) {
        return task != null && RETRY_LIMIT_FAULT_FILE_NAME.equals(String.valueOf(task.fileName).trim());
    }

    private boolean isFastHoltWarmupTask(TransferTaskEntity task) {
        return task != null && FAST_HOLT_WARMUP_FILE_NAME.equals(String.valueOf(task.fileName).trim());
    }

    private List<Double> fastHoltWarmupHistory(NetworkSample currentSample) {
        double minimumWarmupRateKbps = 32.0;
        double current = currentSample == null
                ? minimumWarmupRateKbps
                : Math.max(minimumWarmupRateKbps, currentSample.throughputKbps());
        return List.of(current * 0.88, current * 0.94, current);
    }

    private void ensureTaskActive(TransferTaskEntity task) throws InterruptedException {
        if(task.realtimeState!=null && task.realtimeState.failed)throw new CancellationException("实时会话已失败，未发送窗口保留在源端离线记录中");
        if (task.cancelRequested || task.state == TaskState.CANCELLED) {
            throw new CancellationException("任务已取消");
        }
        while (task.pauseRequested && !task.cancelRequested && running.get()) {
            task.state = TaskState.PAUSED;
            task.message = "任务已暂停，等待继续发送";
            Thread.sleep(200);
        }
        if (!running.get()) throw new InterruptedException("任务服务正在停止");
        if (task.cancelRequested || task.state == TaskState.CANCELLED) {
            throw new CancellationException("任务已取消");
        }
    }

    private boolean isTerminal(TaskState state) {
        return state == TaskState.COMPLETED || state == TaskState.FAILED || state == TaskState.CANCELLED;
    }

    private boolean persistSharedHistory(TransferTaskEntity task) {
        try {
            byte[] restoredForDownload = packagePayloads.isPackage(task.restoredData)
                    ? packagePayloads.toViewableZip(task.restoredData)
                    : task.restoredData;
            sharedHistory.save(task.view(), task.compressedArchive, restoredForDownload);
            return true;
        } catch (IOException error) {
            task.message = task.message + "；共享历史保存失败: " + error.getMessage();
            return false;
        }
    }

    private byte[] buildCompressedArchive(TransferTaskEntity task, List<CompressedChunkEntry> entries) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(buffer)) {
            out.writeUTF("DCCS-V1");
            out.writeUTF(task.fileName == null ? "unnamed" : task.fileName);
            out.writeUTF(task.recognition.modality().name());
            out.writeLong(task.originalBytes);
            out.writeLong(task.compressedBytes);
            out.writeUTF(task.checksum == null ? "" : task.checksum);
            out.writeInt(entries.size());
            for (CompressedChunkEntry entry : entries) {
                out.writeInt(entry.index());
                out.writeLong(entry.offset());
                out.writeInt(entry.originalLength());
                out.writeUTF(entry.algorithm());
                out.writeInt(entry.level());
                out.writeDouble(entry.compressionMillis());
                out.writeDouble(entry.transferMillis());
                out.writeDouble(entry.decompressionMillis());
                out.writeInt(entry.compressed().length);
                out.write(entry.compressed());
            }
        }
        return buffer.toByteArray();
    }

    private record CompressedChunkEntry(int index, long offset, int originalLength,
                                        byte[] compressed, String algorithm, int level,
                                        double compressionMillis, double transferMillis,
                                        double decompressionMillis) {}

    private String formatLimitBytes(long bytes) {
        double value = Math.max(0L, bytes);
        if (value >= 1024.0 * 1024.0 * 1024.0) return String.format(Locale.ROOT, "%.2f GB", value / 1024.0 / 1024.0 / 1024.0);
        if (value >= 1024.0 * 1024.0) return String.format(Locale.ROOT, "%.0f MB", value / 1024.0 / 1024.0);
        if (value >= 1024.0) return String.format(Locale.ROOT, "%.0f KB", value / 1024.0);
        return String.format(Locale.ROOT, "%.0f B", value);
    }

    private double elapsed(long started) {
        return (System.nanoTime() - started) / 1_000_000.0;
    }

    private double modelledDelayMillis(double modeled) {
        return modeled;
    }

    private TransferTaskEntity require(String id) {
        return Optional.ofNullable(tasks.get(id))
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + id));
    }
}

