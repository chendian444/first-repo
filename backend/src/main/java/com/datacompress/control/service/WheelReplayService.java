package com.datacompress.control.service;

import com.datacompress.control.algorithm.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import jakarta.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;

@Service
public class WheelReplayService {
    public record Config(String algorithm,int level,String capture,String timing,boolean loop,boolean externalEnabled,String udpHost,int udpPort,String sourceMode,String listenHost,int listenPort,String strategyMode){
        public Config {if(strategyMode==null)strategyMode="MANUAL";if(capture==null)capture="";}
        public Config(String a,int l,String c,String t,boolean loop,boolean external,String host,int port,String source,String bind,int listen){this(a,l,c,t,loop,external,host,port,source,bind,listen,"MANUAL");}
    }
    private final ObjectMapper mapper;private final AlgorithmRegistry registry;private final WheelReplayCodec codec;
    private final int inputPort,receivePort;
    private final TransferTaskService transfers;private final WheelRecordingService recordings;private final String runtimeRole,receiveBind;
    private int inflight;
    private final ExecutorService io=Executors.newCachedThreadPool(r->{Thread t=new Thread(r,"wheel-replay-io");t.setDaemon(true);return t;});
    private final ScheduledExecutorService clock=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"wheel-replay-1hz");t.setDaemon(true);return t;});
    private DatagramSocket ingress,receiver,liveSocket;private volatile boolean closing;
    private String liveSchema="";private String liveSource="";private long liveBoot,lastLiveSeq=-1,lastLiveUp;
    private final WheelCaptureStore captures;
    private WheelCaptureStore.Entry sourceCapture;
    private Config desired=new Config("DEFLATE",6,"","FIXED30",false,true,"127.0.0.1",19031,"REPLAY","0.0.0.0",9010);
    private volatile String run="";private String phase="IDLE",error="";
    private final List<JsonNode> pending=new ArrayList<>();private final Deque<JsonNode> history=new ArrayDeque<>(),packetHistory=new ArrayDeque<>();
    private final Set<Long> inputIds=new LinkedHashSet<>(),packetIds=new LinkedHashSet<>();
    private JsonNode latest,lastPacket;private long latestAt,lastPacketAt,lastPacketOrdinal=-1;
    private long sourceSent,inputAccepted,decodedFrames,packetsSent,packetsReceived,sourceBytes,rawBytes,compressedBytes,udpBytes,externalSent,errors,sourceDuplicates;
    private long packetSeq,startedMs,windowStart,sourceEndNanos,nextFlushNanos;private double compressMs,lastIntervalMs;private long lastRxNanos;
    private volatile boolean sourceFinished;private boolean stopRequested;private Future<?> producer;private ScheduledFuture<?> tick;
    public WheelReplayService(ObjectMapper mapper,AlgorithmRegistry registry,
       @Value("${wheel.replay.input-port:19020}")int inputPort,@Value("${wheel.replay.receive-port:19021}")int receivePort,TransferTaskService transfers,WheelRecordingService recordings,@Value("${wheel.runtime.role:sender}")String role,@Value("${wheel.receiver.bind:0.0.0.0}")String receiveBind,WheelCaptureStore captures){
        this.mapper=mapper;this.registry=registry;this.codec=new WheelReplayCodec(mapper,registry);this.inputPort=inputPort;this.receivePort=receivePort;this.transfers=transfers;this.recordings=recordings;this.runtimeRole=role;this.receiveBind=receiveBind;this.captures=captures;this.desired=withCapture(desired,captures.selected());
    }
    @PostConstruct public void open() throws Exception {
        ingress=new DatagramSocket(new InetSocketAddress("127.0.0.1",inputPort));
        try{receiver=new DatagramSocket(new InetSocketAddress(runtimeRole.equals("receiver")?receiveBind:"127.0.0.1",receivePort));}
        catch(Exception e){ingress.close();throw e;}
        ingress.setReceiveBufferSize(1<<20);receiver.setReceiveBufferSize(1<<20);
        if(runtimeRole.equals("receiver"))phase="LISTENING";
        io.submit(this::receiveInput);io.submit(this::receiveOutput);
    }
    public synchronized Map<String,Object> options()throws java.io.IOException{
        List<Map<String,Object>> algorithms=new ArrayList<>();
        for(String name:WheelReplayCodec.ALGORITHMS){var a=registry.require(name);algorithms.add(Map.of("name",name,"minLevel",a.minLevel(),"maxLevel",name.equals("LZMA")?6:a.maxLevel(),"defaultLevel",a.defaultLevel(),"supportsLevel",a.supportsLevel()));}
        return Map.of("algorithms",algorithms,"captures",captures.list().stream().map(WheelCaptureStore.Entry::id).toList(),"sourceHz",30,"outputHz",1,"inputPort",ingress.getLocalPort(),"receivePort",receiver.getLocalPort(),"runtimeRole",runtimeRole,"captureFiles",captures.list(),"maxCaptureBytes",WheelCapture.MAX_BYTES);
    }
    private boolean active(){return List.of("RUNNING","DRAINING","STOPPING").contains(phase);}
    public synchronized Config configure(Config c){
        if(c==null)throw new IllegalArgumentException("缺少配置");if(!List.of("MANUAL","AUTO").contains(c.strategyMode()))throw new IllegalArgumentException("需要AUTO/MANUAL策略模式");codec.validate(c.algorithm(),c.level());
        if(!List.of("REPLAY","LIVE_UDP").contains(c.sourceMode()) || c.listenHost()==null || !c.listenHost().matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || Arrays.stream(c.listenHost().split("\\.")).anyMatch(s->Integer.parseInt(s)>255) || c.listenPort()<1024 || c.listenPort()>65535 || c.listenPort()==ingress.getLocalPort() || c.listenPort()==receiver.getLocalPort())throw new IllegalArgumentException("数据源/UDP监听地址或端口无效");
        if(!List.of("FIXED30","CAPTURE_TIME").contains(c.timing()))throw new IllegalArgumentException("时序选项无效");
        if(c.sourceMode().equals("REPLAY") && !captures.contains(c.capture()))throw new IllegalArgumentException("请先上传并选择抓包文件");
        if(c.udpHost()==null || !c.udpHost().matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || Arrays.stream(c.udpHost().split("\\.")).anyMatch(s->Integer.parseInt(s)>255) || c.udpPort()<1024 || c.udpPort()>65535)throw new IllegalArgumentException("需要有效IPv4和1024~65535端口");
        if(c.externalEnabled() && c.udpPort()==ingress.getLocalPort() && c.udpHost().equals("127.0.0.1"))throw new IllegalArgumentException("外发目标不能是源输入端口");
        if(c.externalEnabled() && c.sourceMode().equals("LIVE_UDP") && c.udpPort()==c.listenPort() && (c.udpHost().equals("127.0.0.1") || c.udpHost().equals(c.listenHost())))throw new IllegalArgumentException("外发目标不能回送到实物输入端口");
        if(active() && (!c.sourceMode().equals(desired.sourceMode()) || !c.listenHost().equals(desired.listenHost()) || c.listenPort()!=desired.listenPort() || !c.capture().equals(desired.capture()) || !c.timing().equals(desired.timing()) || c.loop()!=desired.loop()))throw new IllegalArgumentException("运行中可修改算法、等级和接收目标；数据源配置请先停止");
        try{if(c.sourceMode().equals("REPLAY"))captures.select(c.capture());}catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        desired=c;return desired;
    }
    private static Config withCapture(Config c,String id){return new Config(c.algorithm(),c.level(),id,c.timing(),c.loop(),c.externalEnabled(),c.udpHost(),c.udpPort(),"REPLAY",c.listenHost(),c.listenPort(),c.strategyMode());}
    public synchronized WheelCaptureStore.Entry uploadCapture(String name,byte[] bytes)throws java.io.IOException {
        if(runtimeRole.equals("receiver"))throw new IllegalArgumentException("请在发送端上传抓包文件");
        if(active())throw new IllegalArgumentException("请先停止当前传输，再上传抓包");
        var entry=captures.upload(name,bytes);captures.select(entry.id());desired=withCapture(desired,entry.id());error="";if(phase.equals("FAILED"))phase="IDLE";if(!entry.hasCaptureTime())desired=new Config(desired.algorithm(),desired.level(),desired.capture(),"FIXED30",desired.loop(),desired.externalEnabled(),desired.udpHost(),desired.udpPort(),desired.sourceMode(),desired.listenHost(),desired.listenPort(),desired.strategyMode());return entry;
    }
    public synchronized Map<String,Object> start() throws Exception {
        if(runtimeRole.equals("receiver"))throw new IllegalArgumentException("接收端不启动数据源，请在发送端启动");
        if(active())throw new IllegalArgumentException("回放已经运行");
        List<WheelCapture.Row> rows=null;
        if(desired.sourceMode().equals("REPLAY")){
            var parsed=captures.load(desired.capture());
            if(desired.timing().equals("CAPTURE_TIME") && !parsed.hasCaptureTime())throw new IllegalArgumentException("该文件没有完整抓包时间戳，请选择30 Hz时序");
            rows=parsed.rows();sourceCapture=captures.describe(desired.capture());
        }else sourceCapture=null;
        if(desired.sourceMode().equals("LIVE_UDP"))try{liveSocket=new DatagramSocket(new InetSocketAddress(desired.listenHost(),desired.listenPort()));}
        catch(BindException occupied){throw new IllegalArgumentException("在线UDP监听端口 "+desired.listenPort()+" 已被占用。原测控终端通常监听8008，请使用单向镜像到9010，或为本系统配置独占端口。",occupied);}
        if(tick!=null)tick.cancel(false);
        run=UUID.randomUUID().toString();String id=run;transfers.openRealtimeSession(id,desired.sourceMode(),"udp://"+(desired.sourceMode().equals("LIVE_UDP")?desired.listenHost()+":"+desired.listenPort():"127.0.0.1:"+ingress.getLocalPort()),(desired.externalEnabled()?desired.udpHost()+":"+desired.udpPort():"127.0.0.1:"+receiver.getLocalPort()));recordings.begin("sender",id);phase="RUNNING";error="";pending.clear();history.clear();packetHistory.clear();inputIds.clear();packetIds.clear();latest=null;lastPacket=null;
        sourceSent=inputAccepted=decodedFrames=packetsSent=packetsReceived=sourceBytes=rawBytes=compressedBytes=udpBytes=externalSent=errors=sourceDuplicates=packetSeq=0;
        compressMs=lastIntervalMs=0;lastRxNanos=0;latestAt=lastPacketAt=0;lastPacketOrdinal=-1;
        inflight=0;sourceFinished=false;stopRequested=false;liveSchema="";liveSource="";liveBoot=0;lastLiveSeq=-1;startedMs=windowStart=System.currentTimeMillis();Config sourceConfig=desired;List<WheelCapture.Row> data=rows;
        nextFlushNanos=System.nanoTime()+1000000000L;
        tick=clock.schedule(()->flush(id),1,TimeUnit.SECONDS);
        DatagramSocket live=liveSocket;WheelCaptureStore.Entry captureSnapshot=sourceCapture;
        producer=desired.sourceMode().equals("LIVE_UDP")?io.submit(()->receiveLive(id,live)):io.submit(()->produce(id,data,sourceConfig,captureSnapshot));return status();
    }
    public synchronized Map<String,Object> stop(){
        if(active()){stopRequested=true;phase="STOPPING";if(liveSocket!=null)liveSocket.close();if(producer!=null)producer.cancel(true);sourceFinished=true;sourceEndNanos=System.nanoTime();}
        return status();
    }
    private void receiveLive(String id,DatagramSocket socket){
        long ordinal=0;Map<String,JsonNode> seen=new LinkedHashMap<>();
        try{
            socket.setReceiveBufferSize(1<<20);
            while(!socket.isClosed() && id.equals(run)){
                byte[] bytes=new byte[8193];DatagramPacket packet=new DatagramPacket(bytes,bytes.length);socket.receive(packet);
                synchronized(this){if(!id.equals(run) || stopRequested)continue;sourceSent++;}
                try{
                    if(packet.getLength()>8192)throw new IllegalArgumentException("实物UDP超过8192字节");
                    byte[] original=Arrays.copyOf(bytes,packet.getLength());JsonNode status=WheelCapture.readStatus(mapper,original);
                    synchronized(this){
                        if(!id.equals(run) || stopRequested)continue;
                        String schema=WheelCapture.statusSchema(status);if(liveSchema.isEmpty())liveSchema=schema;else if(!liveSchema.equals(schema))throw new IllegalArgumentException("当前实物会话的status字段布局变化，请停止并重新开始");
                        String source=packet.getAddress().getHostAddress();
                        if(liveSource.isEmpty())liveSource=source;
                        if(!source.equals(liveSource))throw new IllegalArgumentException("当前会话已锁定单一来源IP "+liveSource);
                        long seq=status.get("seq").asLong(),up=status.get("up_ms").asLong();
                        if(lastLiveSeq>=0 && seq<100 && lastLiveSeq-seq>100 && lastLiveUp-up>5000 && !(lastLiveUp>0xffff0000L && up<65536)){liveBoot++;seen.clear();lastLiveSeq=-1;}
                        if(lastLiveSeq<0 || ((seq-lastLiveSeq)&0xffffffffL)<0x80000000L){lastLiveSeq=seq;lastLiveUp=up;}
                        String key=liveBoot+":"+seq+":"+up;
                        if(seen.containsKey(key)){if(!seen.get(key).equals(status))throw new IllegalArgumentException("相同源计数内容冲突");sourceDuplicates++;continue;}
                        if(pending.size()>=256)throw new IllegalArgumentException("一秒输入超过256帧");
                        seen.put(key,status);if(seen.size()>2048)seen.remove(seen.keySet().iterator().next());
                        ObjectNode f=mapper.createObjectNode().put("schema","cubli.replay.source.v2").put("runId",id).put("ordinal",ordinal++).put("loopIndex",liveBoot).put("origin","LIVE_UDP").put("sourceEndpoint",source+":"+packet.getPort()).put("receivedUnixMs",System.currentTimeMillis());
                        f.put("statusSchema",schema).put("rawStatusJson",new String(original,StandardCharsets.UTF_8));f.putNull("captureUnixMs");f.set("status",status);pending.add(f);inputAccepted++;sourceBytes+=packet.getLength();recordings.source(id,f);
                    }
                }catch(Exception e){synchronized(this){if(id.equals(run))fail(e);}}
            }
        }catch(Exception e){synchronized(this){if(id.equals(run) && !stopRequested && !closing)fail(e);}}
        finally{socket.close();}
    }
    private void produce(String id,List<WheelCapture.Row> rows,Config c,WheelCaptureStore.Entry capture){
        long ordinal=0;int loop=0;
        try(DatagramSocket tx=new DatagramSocket()){
            do{
                long base=System.nanoTime();
                for(int index=0;index<rows.size();index++){
                    var row=rows.get(index);long delay=c.timing().equals("FIXED30")?Math.round(index*1e9/30):(row.captureMs()-rows.get(0).captureMs())*1000000;
                    long remaining;
                    while((remaining=base+delay-System.nanoTime())>0){LockSupport.parkNanos(Math.min(remaining,10000000));if(Thread.currentThread().isInterrupted() || !id.equals(run))return;}
                    if(Thread.currentThread().isInterrupted() || !id.equals(run))return;
                    ObjectNode frame=mapper.createObjectNode().put("schema","cubli.replay.source.v2").put("runId",id).put("origin","REPLAY").put("ordinal",ordinal++).put("loopIndex",loop)
                        .put("replayElapsedMs",c.timing().equals("FIXED30")?Math.round((ordinal-1)*1000.0/30):loop*(rows.get(rows.size()-1).captureMs()-rows.get(0).captureMs()+33)+row.captureMs()-rows.get(0).captureMs())
                        .put("captureIndex",index).put("captureId",c.capture()).put("captureName",capture.name());
                    frame.put("statusSchema",WheelCapture.statusSchema(row.status())).put("rawStatusJson",row.rawStatusJson());
                    if(capture.hasCaptureTime())frame.put("captureUnixMs",row.captureMs());else frame.putNull("captureUnixMs");frame.set("status",row.status());
                    byte[] bytes=mapper.writeValueAsBytes(frame);tx.send(new DatagramPacket(bytes,bytes.length,InetAddress.getLoopbackAddress(),ingress.getLocalPort()));
                    synchronized(this){if(id.equals(run)){sourceSent++;sourceBytes+=mapper.writeValueAsBytes(row.status()).length;}}
                }
                // Preserve the final sample interval between repeats; no repeated-file burst.
                if(c.loop())Thread.sleep(c.timing().equals("FIXED30")?33:33);
                loop++;
            }while(c.loop() && id.equals(run) && !Thread.currentThread().isInterrupted());
        }catch(Exception e){synchronized(this){if(id.equals(run) && !stopRequested)fail(e);}}
        finally{synchronized(this){if(id.equals(run)){sourceFinished=true;sourceEndNanos=System.nanoTime();if(phase.equals("RUNNING"))phase="DRAINING";}}}
    }
    private void receiveInput(){
        while(!closing){try{
            byte[] bytes=new byte[8193];DatagramPacket p=new DatagramPacket(bytes,bytes.length);ingress.receive(p);
            if(p.getLength()>8192)throw new IllegalArgumentException("源UDP过大");
            JsonNode f=mapper.readTree(Arrays.copyOf(bytes,p.getLength()));
            if(!"cubli.replay.source.v2".equals(f.path("schema").asText()))throw new IllegalArgumentException("源协议不符");
            WheelCapture.validate(f.path("status"));
            if(!f.path("ordinal").isIntegralNumber() || f.get("ordinal").asLong()<0 || !f.path("loopIndex").isIntegralNumber())throw new IllegalArgumentException("无效源编号");
            synchronized(this){
                if(!f.path("runId").asText().equals(run) || !active())continue;
                long ordinal=f.get("ordinal").asLong();if(inputIds.contains(ordinal)){sourceDuplicates++;continue;}
                if(pending.size()>=256)throw new IllegalArgumentException("一秒输入超过256帧");
                inputIds.add(ordinal);if(inputIds.size()>4096)inputIds.remove(inputIds.iterator().next());
                ((ObjectNode)f).put("receivedUnixMs",System.currentTimeMillis());pending.add(f);inputAccepted++;recordings.source(run,f);
            }
        }catch(Exception e){if(!closing)synchronized(this){fail(e);}}}
    }
    private void flush(String id){
        List<JsonNode> frames;Config c;long seq,start,end;
        synchronized(this){
            if(!id.equals(run) || !active())return;
            frames=new ArrayList<>(pending);pending.clear();c=desired;seq=packetSeq++;start=windowStart;end=System.currentTimeMillis();windowStart=end;
        }
        // Compression never drops repeated-valued source samples; retain their unique ordinals.
        Map<Long,Long> anchors=new HashMap<>();for(JsonNode f:frames)anchors.putIfAbsent(f.path("loopIndex").asLong(),f.path("status").path("seq").asLong());
        frames.sort(Comparator.comparingLong((JsonNode f)->f.path("loopIndex").asLong()).thenComparingLong(f->((f.path("status").path("seq").asLong()-anchors.get(f.path("loopIndex").asLong())+0x80000000L)&0xffffffffL)-0x80000000L));
        synchronized(this){inflight++;}
        try{
            byte[] raw=codec.window(id,frames);
            transfers.submitRealtimeWindow(id,seq,raw,frames.size(),c.strategyMode(),c.algorithm(),c.level(),(original,compressed,algorithm,level)->deliverWindow(id,seq,start,end,c,frames,original,compressed,algorithm,level)).whenComplete((result,failure)->{
                synchronized(this){
                    if(!id.equals(run))return;inflight--;
                    if(failure!=null){fail(new IllegalStateException(failure));phase="FAILED";if(tick!=null)tick.cancel(false);if(liveSocket!=null)liveSocket.close();if(producer!=null)producer.cancel(true);recordings.event("sender",id,"ERROR",error);}
                    else{rawBytes+=((Number)result.get("rawBytes")).longValue();compressedBytes+=((Number)result.get("compressedBytes")).longValue();compressMs=((Number)result.get("compressionMillis")).doubleValue();finishIfDrained(id);}
                }
            });
        }catch(Exception e){synchronized(this){inflight--;fail(e);phase="FAILED";transfers.failRealtimeSession(id,error);if(liveSocket!=null)liveSocket.close();if(producer!=null)producer.cancel(true);recordings.event("sender",id,"ERROR",error);}}
        synchronized(this){
            finishIfDrained(id);
            if(id.equals(run) && active()){
                long now=System.nanoTime();do{nextFlushNanos+=1000000000L;}while(nextFlushNanos<=now);
                tick=clock.schedule(()->flush(id),nextFlushNanos-now,TimeUnit.NANOSECONDS);
            }
        }
    }
    private void finishIfDrained(String id){
        if(id.equals(run) && active() && sourceFinished && pending.isEmpty() && inflight==0 && (desired.sourceMode().equals("LIVE_UDP") || sourceSent==inputAccepted || System.nanoTime()-sourceEndNanos>3000000000L)){
            phase=stopRequested?"STOPPED":sourceSent==inputAccepted?"COMPLETED":"COMPLETED_WITH_GAPS";if(tick!=null)tick.cancel(false);transfers.finishRealtimeSession(id);recordings.event("sender",id,"END","源已结束，统一任务全部窗口已处理；"+phase);
        }
    }
    private RealtimeTransport.Receipt deliverWindow(String id,long seq,long start,long end,Config c,List<JsonNode> frames,byte[] raw,byte[] compressed,String algorithm,int level)throws Exception{
        var encoded=codec.wrap(id,seq,start,end,algorithm,level,frames.size(),raw,compressed,0);
        com.fasterxml.jackson.databind.node.ObjectNode p=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(encoded.wire());
        p.put("destinationHost",c.externalEnabled()?c.udpHost():"127.0.0.1").put("destinationPort",c.externalEnabled()?c.udpPort():receiver.getLocalPort());
        p.put("taskId",id).put("windowTaskId",id+"-w"+seq).put("strategyMode",c.strategyMode()).put("sha256",sha256(raw));
        synchronized(this){p.put("endOfStream",sourceFinished && pending.isEmpty() && seq==packetSeq-1);}
        byte[] wire=mapper.writeValueAsBytes(p);if(wire.length>WheelReplayCodec.MAX_WIRE)throw new IllegalArgumentException("UDP消息超过60000字节");
        InetAddress target=InetAddress.getByName(c.externalEnabled()?c.udpHost():"127.0.0.1");int port=c.externalEnabled()?c.udpPort():receiver.getLocalPort();
        try(DatagramSocket tx=new DatagramSocket()){
            tx.connect(target,port);tx.setSoTimeout(2000);recordings.packet("sender",id,wire,frames);long t0=System.nanoTime();tx.send(new DatagramPacket(wire,wire.length));
            synchronized(this){if(id.equals(run)){packetsSent++;udpBytes+=wire.length;if(c.externalEnabled())externalSent++;}}
            byte[] bytes=new byte[4096];DatagramPacket ack=new DatagramPacket(bytes,bytes.length);tx.receive(ack);JsonNode receipt=mapper.readTree(Arrays.copyOf(bytes,ack.getLength()));
            if(!"cubli.receipt".equals(receipt.path("type").asText()) || !id.equals(receipt.path("runId").asText()) || receipt.path("packetSeq").asLong(-1)!=seq || !sha256(raw).equals(receipt.path("sha256").asText()))throw new IllegalStateException("接收端摘要确认不匹配");
            double elapsed=(System.nanoTime()-t0)/1e6,dms=receipt.path("decompressionMillis").asDouble();
            recordings.event("sender",id,"ACK","窗口 "+seq+" 收到 "+target.getHostAddress()+":"+port+" SHA-256确认");
            transfers.updateRealtimeTarget(id,target.getHostAddress()+":"+port);
            double interval;
            synchronized(this){interval=lastIntervalMs>0?lastIntervalMs:1000;}
            if(c.externalEnabled())acceptPacket(codec.decode(wire),wire,true);
            // The original copy is trusted only after the receiving machine confirms its SHA-256.
            return new RealtimeTransport.Receipt(raw.clone(),Math.max(.001,elapsed-dms),dms,wire.length,interval);
        }catch(PortUnreachableException e){throw new WheelLinkException("UDP目标 "+target.getHostAddress()+":"+port+" 不可达。请先启动接收端并确认UDP监听端口；本机双端测试使用127.0.0.1:19031。",e);}
        catch(SocketTimeoutException e){throw new WheelLinkException("等待 "+target.getHostAddress()+":"+port+" 的UDP校验确认超时。请检查接收端、目标IP/UDP端口及防火墙；网页端口18090不用于遥测UDP。",e);}
    }
    private static String sha256(byte[] raw)throws Exception{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(raw));}
    private void receiveOutput(){
        while(!closing){try{
            byte[] bytes=new byte[65535];DatagramPacket packet=new DatagramPacket(bytes,bytes.length);receiver.receive(packet);byte[] wire=Arrays.copyOf(bytes,packet.getLength());var decoded=codec.decode(wire);JsonNode envelope=decoded.envelope();String id=envelope.path("runId").asText();
            if(!id.matches("[a-fA-F0-9-]{36}"))throw new IllegalArgumentException("无效接收会话ID");
            if(!sha256(decoded.raw()).equals(envelope.path("sha256").asText()))throw new IllegalArgumentException("接收SHA-256不符");
            if(!runtimeRole.equals("receiver") && !id.equals(run))continue;
            acceptPacket(decoded,wire,false);
            var receipt=mapper.createObjectNode().put("type","cubli.receipt").put("runId",id).put("packetSeq",envelope.path("packetSeq").asLong()).put("sha256",sha256(decoded.raw())).put("decompressionMillis",decoded.decompressionMillis());
            byte[] ack=mapper.writeValueAsBytes(receipt);receiver.send(new DatagramPacket(ack,ack.length,packet.getAddress(),packet.getPort()));
        }catch(Exception e){if(!closing)synchronized(this){fail(e);}}}
    }
    private synchronized void acceptPacket(WheelReplayCodec.Decoded decoded,byte[] wire,boolean remoteConfirmed){
        JsonNode envelope=decoded.envelope();String id=envelope.path("runId").asText();
        if(runtimeRole.equals("receiver") && !id.equals(run)){
            run=id;phase="RECEIVING";history.clear();packetHistory.clear();packetIds.clear();latest=null;lastPacket=null;lastPacketOrdinal=-1;packetsReceived=decodedFrames=rawBytes=compressedBytes=udpBytes=0;errors=0;error="";lastRxNanos=0;lastIntervalMs=0;recordings.begin("receiver",run);
        }
        if(!id.equals(run))return;
        if(runtimeRole.equals("receiver") && phase.equals("STALE"))phase="RECEIVING";
        long seq=envelope.path("packetSeq").asLong();if(packetIds.contains(seq))return;
        if(!remoteConfirmed)recordings.packet("receiver",id,wire,decoded.frames());
        packetIds.add(seq);if(packetIds.size()>2048)packetIds.remove(packetIds.iterator().next());
        if(runtimeRole.equals("receiver")){rawBytes+=envelope.path("rawBytes").asLong();compressedBytes+=envelope.path("compressedBytes").asLong();udpBytes+=wire.length;}
        packetsReceived++;decodedFrames+=decoded.frames().size();long now=System.nanoTime();if(lastRxNanos!=0)lastIntervalMs=(now-lastRxNanos)/1e6;lastRxNanos=now;
        ObjectNode summary=((ObjectNode)envelope).deepCopy();summary.remove("payload");summary.put("receivedUnixMs",System.currentTimeMillis()).put("udpBytes",wire.length);packetHistory.add(summary);if(packetHistory.size()>30)packetHistory.removeFirst();
        for(JsonNode f:decoded.frames()){
            history.add(f);if(history.size()>600)history.removeFirst();long delta=latest==null?1:(f.path("status").path("seq").asLong()-latest.path("status").path("seq").asLong())&0xffffffffL;
            if(latest==null || f.path("loopIndex").asInt()>latest.path("loopIndex").asInt() || (f.path("loopIndex").asInt()==latest.path("loopIndex").asInt() && delta>0 && delta<0x80000000L)){latest=f;latestAt=System.currentTimeMillis();}
        }
        if(seq>lastPacketOrdinal){lastPacketOrdinal=seq;lastPacket=envelope;lastPacketAt=System.currentTimeMillis();}
        if(runtimeRole.equals("receiver") && envelope.path("endOfStream").asBoolean())phase=lastPacketOrdinal+1==packetsReceived?"COMPLETED":"COMPLETED_WITH_GAPS";
    }
    private void fail(Exception e){errors++;error=WheelLinkException.describe(e);}
    public synchronized Map<String,Object> status(){
        Map<String,Object> s=new LinkedHashMap<>();long now=System.currentTimeMillis();if(runtimeRole.equals("receiver") && phase.equals("RECEIVING") && lastPacketAt>0 && now-lastPacketAt>3000)phase="STALE";
        s.put("runtimeRole",runtimeRole);s.put("transferTaskId",run);s.put("inflightWindows",inflight);s.put("receiptMode",desired.externalEnabled()?"REMOTE_UDP_SHA256_ACK":"LOCAL_UDP_SHA256_ACK");s.put("senderRecording",runtimeRole.equals("sender")?recordings.status("sender",run):Map.of());s.put("receiverRecording",recordings.status("receiver",run));s.put("phase",phase);s.put("runId",run);s.put("origin",desired.sourceMode());s.put("liveSource",liveSource);s.put("config",desired);s.put("sourceSent",sourceSent);s.put("inputAccepted",inputAccepted);s.put("decodedFrames",decodedFrames);
        s.put("packetsSent",packetsSent);s.put("packetsReceived",packetsReceived);s.put("sourceBytes",sourceBytes);s.put("rawBytes",rawBytes);s.put("compressedBytes",compressedBytes);s.put("udpBytes",udpBytes);s.put("externalSent",externalSent);
        s.put("errors",errors);s.put("sourceDuplicates",sourceDuplicates);s.put("error",error);s.put("compressMs",compressMs);s.put("lastIntervalMs",lastIntervalMs);s.put("bufferedFrames",pending.size());
        s.put("latest",latest);s.put("lastPacket",lastPacket);s.put("packetHistory",List.copyOf(packetHistory));s.put("history",List.copyOf(history));s.put("lastPacketAgeMs",lastPacketAt==0?null:now-lastPacketAt);
        boolean usable=latest!=null && latest.path("status").path("valid").asBoolean() && latest.path("status").path("age_ms").asLong()>=0 && latest.path("status").path("age_ms").asLong()<200;
        s.put("sourceValid",usable);s.put("online",usable && now-latestAt<2500);s.put("inputPort",ingress==null?inputPort:ingress.getLocalPort());s.put("receivePort",receiver==null?receivePort:receiver.getLocalPort());
        s.put("sourceCaptureFrames",sourceCapture==null?0:sourceCapture.frames());s.put("sourceCapture",sourceCapture);return s;
    }
    @PreDestroy public void close(){closing=true;run="closed";if(liveSocket!=null)liveSocket.close();if(ingress!=null)ingress.close();if(receiver!=null)receiver.close();if(producer!=null)producer.cancel(true);clock.shutdownNow();io.shutdownNow();}
}
