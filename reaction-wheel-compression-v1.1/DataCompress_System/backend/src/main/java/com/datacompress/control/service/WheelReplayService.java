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
    public record Config(String algorithm,int level,String capture,String timing,boolean loop,boolean externalEnabled,String udpHost,int udpPort,String sourceMode,String listenHost,int listenPort){}
    private final ObjectMapper mapper;private final AlgorithmRegistry registry;private final WheelReplayCodec codec;
    private final int inputPort,receivePort;
    private final ExecutorService io=Executors.newCachedThreadPool(r->{Thread t=new Thread(r,"wheel-replay-io");t.setDaemon(true);return t;});
    private final ScheduledExecutorService clock=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"wheel-replay-1hz");t.setDaemon(true);return t;});
    private DatagramSocket ingress,receiver,liveSocket;private volatile boolean closing;
    private String liveSource="";private long liveBoot,lastLiveSeq=-1,lastLiveUp;
    private final Map<String,List<WheelCapture.Row>> captures=new HashMap<>();
    private Config desired=new Config("DEFLATE",6,"JSONL","FIXED30",false,false,"127.0.0.1",19022,"REPLAY","0.0.0.0",8008);
    private volatile String run="";private String phase="IDLE",error="";
    private final List<JsonNode> pending=new ArrayList<>();private final Deque<JsonNode> history=new ArrayDeque<>(),packetHistory=new ArrayDeque<>();
    private final Set<Long> inputIds=new LinkedHashSet<>(),packetIds=new LinkedHashSet<>();
    private JsonNode latest,lastPacket;private long latestAt,lastPacketAt,lastPacketOrdinal=-1;
    private long sourceSent,inputAccepted,decodedFrames,packetsSent,packetsReceived,sourceBytes,rawBytes,compressedBytes,udpBytes,externalSent,errors,sourceDuplicates;
    private long packetSeq,startedMs,windowStart,sourceEndNanos,nextFlushNanos;private double compressMs,lastIntervalMs;private long lastRxNanos;
    private volatile boolean sourceFinished;private boolean stopRequested;private Future<?> producer;private ScheduledFuture<?> tick;
    public WheelReplayService(ObjectMapper mapper,AlgorithmRegistry registry,
       @Value("${wheel.replay.input-port:19020}")int inputPort,@Value("${wheel.replay.receive-port:19021}")int receivePort){
        this.mapper=mapper;this.registry=registry;this.codec=new WheelReplayCodec(mapper,registry);this.inputPort=inputPort;this.receivePort=receivePort;
    }
    @PostConstruct public void open() throws Exception {
        ingress=new DatagramSocket(new InetSocketAddress("127.0.0.1",inputPort));
        try{receiver=new DatagramSocket(new InetSocketAddress("127.0.0.1",receivePort));}
        catch(Exception e){ingress.close();throw e;}
        ingress.setReceiveBufferSize(1<<20);receiver.setReceiveBufferSize(1<<20);
        io.submit(this::receiveInput);io.submit(this::receiveOutput);
    }
    public synchronized Map<String,Object> options(){
        List<Map<String,Object>> algorithms=new ArrayList<>();
        for(String name:WheelReplayCodec.ALGORITHMS){var a=registry.require(name);algorithms.add(Map.of("name",name,"minLevel",a.minLevel(),"maxLevel",name.equals("LZMA")?6:a.maxLevel(),"defaultLevel",a.defaultLevel(),"supportsLevel",a.supportsLevel()));}
        return Map.of("algorithms",algorithms,"captures",List.of("JSONL","PCAP"),"sourceHz",30,"outputHz",1,"inputPort",ingress.getLocalPort(),"receivePort",receiver.getLocalPort());
    }
    private boolean active(){return List.of("RUNNING","DRAINING","STOPPING").contains(phase);}
    public synchronized Config configure(Config c){
        if(c==null)throw new IllegalArgumentException("缺少配置");codec.validate(c.algorithm(),c.level());
        if(!List.of("REPLAY","LIVE_UDP").contains(c.sourceMode()) || c.listenHost()==null || !c.listenHost().matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || Arrays.stream(c.listenHost().split("\\.")).anyMatch(s->Integer.parseInt(s)>255) || c.listenPort()<1024 || c.listenPort()>65535 || c.listenPort()==ingress.getLocalPort() || c.listenPort()==receiver.getLocalPort())throw new IllegalArgumentException("数据源/UDP监听地址或端口无效");
        if(!List.of("JSONL","PCAP").contains(c.capture()) || !List.of("FIXED30","CAPTURE_TIME").contains(c.timing()))throw new IllegalArgumentException("抓包/时序选项无效");
        if(c.udpHost()==null || !c.udpHost().matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || Arrays.stream(c.udpHost().split("\\.")).anyMatch(s->Integer.parseInt(s)>255) || c.udpPort()<1024 || c.udpPort()>65535)throw new IllegalArgumentException("需要有效IPv4和1024~65535端口");
        if(c.externalEnabled() && c.udpPort()==ingress.getLocalPort() && c.udpHost().equals("127.0.0.1"))throw new IllegalArgumentException("外发目标不能是源输入端口");
        if(c.externalEnabled() && c.sourceMode().equals("LIVE_UDP") && c.udpPort()==c.listenPort() && (c.udpHost().equals("127.0.0.1") || c.udpHost().equals(c.listenHost())))throw new IllegalArgumentException("外发目标不能回送到实物输入端口");
        if(active() && (!c.sourceMode().equals(desired.sourceMode()) || !c.listenHost().equals(desired.listenHost()) || c.listenPort()!=desired.listenPort() || !c.capture().equals(desired.capture()) || !c.timing().equals(desired.timing()) || c.loop()!=desired.loop() || c.externalEnabled()!=desired.externalEnabled() || !c.udpHost().equals(desired.udpHost()) || c.udpPort()!=desired.udpPort()))throw new IllegalArgumentException("运行中仅可修改算法和等级；其他配置请先停止");
        desired=c;return desired;
    }
    public synchronized Map<String,Object> start() throws Exception {
        if(active())throw new IllegalArgumentException("回放已经运行");
        List<WheelCapture.Row> rows=captures.get(desired.capture());
        if(desired.sourceMode().equals("REPLAY") && rows==null){rows=WheelCapture.load(mapper,desired.capture());captures.put(desired.capture(),rows);}
        if(desired.sourceMode().equals("LIVE_UDP"))liveSocket=new DatagramSocket(new InetSocketAddress(desired.listenHost(),desired.listenPort()));
        if(tick!=null)tick.cancel(false);
        run=UUID.randomUUID().toString();String id=run;phase="RUNNING";error="";pending.clear();history.clear();packetHistory.clear();inputIds.clear();packetIds.clear();latest=null;lastPacket=null;
        sourceSent=inputAccepted=decodedFrames=packetsSent=packetsReceived=sourceBytes=rawBytes=compressedBytes=udpBytes=externalSent=errors=sourceDuplicates=packetSeq=0;
        compressMs=lastIntervalMs=0;lastRxNanos=0;latestAt=lastPacketAt=0;lastPacketOrdinal=-1;
        sourceFinished=false;stopRequested=false;liveSource="";liveBoot=0;lastLiveSeq=-1;startedMs=windowStart=System.currentTimeMillis();Config sourceConfig=desired;List<WheelCapture.Row> data=rows;
        nextFlushNanos=System.nanoTime()+1000000000L;
        tick=clock.schedule(()->flush(id),1,TimeUnit.SECONDS);
        DatagramSocket live=liveSocket;
        producer=desired.sourceMode().equals("LIVE_UDP")?io.submit(()->receiveLive(id,live)):io.submit(()->produce(id,data,sourceConfig));return status();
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
                    JsonNode status=mapper.readTree(Arrays.copyOf(bytes,packet.getLength()));WheelCapture.validate(status);
                    synchronized(this){
                        if(!id.equals(run) || stopRequested)continue;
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
                        f.putNull("captureUnixMs");f.set("status",status);pending.add(f);inputAccepted++;sourceBytes+=packet.getLength();
                    }
                }catch(Exception e){synchronized(this){if(id.equals(run))fail(e);}}
            }
        }catch(Exception e){synchronized(this){if(id.equals(run) && !stopRequested && !closing)fail(e);}}
        finally{socket.close();}
    }
    private void produce(String id,List<WheelCapture.Row> rows,Config c){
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
                        .put("captureIndex",index).put("captureUnixMs",row.captureMs());frame.set("status",row.status());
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
                ((ObjectNode)f).put("receivedUnixMs",System.currentTimeMillis());pending.add(f);inputAccepted++;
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
        try(DatagramSocket tx=new DatagramSocket()){
            var encoded=codec.encode(id,seq,start,end,c.algorithm(),c.level(),frames);byte[] bytes=encoded.wire();
            tx.send(new DatagramPacket(bytes,bytes.length,InetAddress.getLoopbackAddress(),receiver.getLocalPort()));
            boolean external=c.externalEnabled() && !(c.udpHost().equals("127.0.0.1") && c.udpPort()==receiver.getLocalPort());
            if(external)tx.send(new DatagramPacket(bytes,bytes.length,InetAddress.getByName(c.udpHost()),c.udpPort()));
            synchronized(this){if(id.equals(run)){packetsSent++;rawBytes+=encoded.rawBytes();compressedBytes+=encoded.compressedBytes();udpBytes+=bytes.length;compressMs=encoded.compressNanos()/1e6;if(external)externalSent++;}}
        }catch(Exception e){synchronized(this){if(id.equals(run))fail(e);}}
        synchronized(this){
            if(id.equals(run) && sourceFinished && pending.isEmpty() && (desired.sourceMode().equals("LIVE_UDP") || sourceSent==inputAccepted || System.nanoTime()-sourceEndNanos>3000000000L)){
                phase=stopRequested?"STOPPED":sourceSent==inputAccepted?"COMPLETED":"COMPLETED_WITH_GAPS";if(tick!=null)tick.cancel(false);
            }
            if(id.equals(run) && active()){
                long now=System.nanoTime();do{nextFlushNanos+=1000000000L;}while(nextFlushNanos<=now);
                tick=clock.schedule(()->flush(id),nextFlushNanos-now,TimeUnit.NANOSECONDS);
            }
        }
    }
    private void receiveOutput(){
        while(!closing){try{
            byte[] bytes=new byte[65535];DatagramPacket p=new DatagramPacket(bytes,bytes.length);receiver.receive(p);byte[] wire=Arrays.copyOf(bytes,p.getLength());
            var decoded=codec.decode(wire);JsonNode envelope=decoded.envelope();
            synchronized(this){
                if(!envelope.path("runId").asText().equals(run))continue;
                long seq=envelope.path("packetSeq").asLong();if(packetIds.contains(seq))continue;
                packetIds.add(seq);if(packetIds.size()>2048)packetIds.remove(packetIds.iterator().next());
                packetsReceived++;decodedFrames+=decoded.frames().size();long now=System.nanoTime();if(lastRxNanos!=0)lastIntervalMs=(now-lastRxNanos)/1e6;lastRxNanos=now;
                ObjectNode summary=((ObjectNode)envelope).deepCopy();summary.remove("payload");summary.put("receivedUnixMs",System.currentTimeMillis()).put("udpBytes",wire.length);packetHistory.add(summary);if(packetHistory.size()>30)packetHistory.removeFirst();
                for(JsonNode f:decoded.frames()){
                    history.add(f);if(history.size()>600)history.removeFirst();
                    long delta=latest==null?1:(f.path("status").path("seq").asLong()-latest.path("status").path("seq").asLong())&0xffffffffL;
                    if(latest==null || f.path("loopIndex").asInt()>latest.path("loopIndex").asInt() || (f.path("loopIndex").asInt()==latest.path("loopIndex").asInt() && delta>0 && delta<0x80000000L)){latest=f;latestAt=System.currentTimeMillis();}
                }
                if(seq>lastPacketOrdinal){lastPacketOrdinal=seq;lastPacket=envelope;lastPacketAt=System.currentTimeMillis();}
            }
        }catch(Exception e){if(!closing)synchronized(this){fail(e);}}}
    }
    private void fail(Exception e){errors++;error=e.getClass().getSimpleName()+": "+e.getMessage();}
    public synchronized Map<String,Object> status(){
        Map<String,Object> s=new LinkedHashMap<>();long now=System.currentTimeMillis();
        s.put("phase",phase);s.put("runId",run);s.put("origin",desired.sourceMode());s.put("liveSource",liveSource);s.put("config",desired);s.put("sourceSent",sourceSent);s.put("inputAccepted",inputAccepted);s.put("decodedFrames",decodedFrames);
        s.put("packetsSent",packetsSent);s.put("packetsReceived",packetsReceived);s.put("sourceBytes",sourceBytes);s.put("rawBytes",rawBytes);s.put("compressedBytes",compressedBytes);s.put("udpBytes",udpBytes);s.put("externalSent",externalSent);
        s.put("errors",errors);s.put("sourceDuplicates",sourceDuplicates);s.put("error",error);s.put("compressMs",compressMs);s.put("lastIntervalMs",lastIntervalMs);s.put("bufferedFrames",pending.size());
        s.put("latest",latest);s.put("lastPacket",lastPacket);s.put("packetHistory",List.copyOf(packetHistory));s.put("history",List.copyOf(history));s.put("lastPacketAgeMs",lastPacketAt==0?null:now-lastPacketAt);
        boolean usable=latest!=null && latest.path("status").path("valid").asBoolean() && latest.path("status").path("age_ms").asLong()>=0 && latest.path("status").path("age_ms").asLong()<200;
        s.put("sourceValid",usable);s.put("online",usable && now-latestAt<2500);s.put("inputPort",ingress==null?inputPort:ingress.getLocalPort());s.put("receivePort",receiver==null?receivePort:receiver.getLocalPort());
        s.put("sourceCaptureFrames",captures.getOrDefault(desired.capture(),List.of()).size());return s;
    }
    @PreDestroy public void close(){closing=true;run="closed";if(liveSocket!=null)liveSocket.close();if(ingress!=null)ingress.close();if(receiver!=null)receiver.close();if(producer!=null)producer.cancel(true);clock.shutdownNow();io.shutdownNow();}
}
