package com.datacompress.control.service;
import com.datacompress.control.algorithm.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
@org.springframework.boot.test.context.SpringBootTest(properties={"wheel.replay.input-port=0","wheel.replay.receive-port=0","app.history.dir=target/test-history","wheel.recording.dir=target/test-recordings","wheel.capture.dir=target/test-captures"})
class WheelReplayTest {
    @org.springframework.beans.factory.annotation.Autowired TransferTaskService transfers;
    @org.springframework.beans.factory.annotation.Autowired WheelRecordingService recordings;
    @org.springframework.beans.factory.annotation.Autowired WheelCaptureStore captures;
    final ObjectMapper mapper=new ObjectMapper();
    final AlgorithmRegistry registry=new AlgorithmRegistry(List.of(new DeflateAlgorithm(),new GzipAlgorithm(),new Bzip2Algorithm(),new LzmaAlgorithm(),new NoneAlgorithm()));
    final WheelReplayCodec codec=new WheelReplayCodec(mapper,registry);
    List<JsonNode> window()throws Exception{
        List<JsonNode> out=new ArrayList<>();var rows=WheelCapture.load(mapper,"JSONL");
        for(int i=0;i<30;i++){ObjectNode f=mapper.createObjectNode().put("ordinal",i).put("loopIndex",0);f.set("status",rows.get(i).status());out.add(f);}return out;
    }
    @Test void pcapAndJsonlAreIdenticalAcrossAll4546Rows()throws Exception{
        var a=WheelCapture.load(mapper,"JSONL");var b=WheelCapture.load(mapper,"PCAP");assertEquals(4546,a.size());assertEquals(a,b);
    }
    @Test void allOfferedAlgorithmsAndBoundaryLevelsActuallyRoundTrip()throws Exception{
        List<JsonNode> input=window();
        for(String name:WheelReplayCodec.ALGORITHMS){var a=registry.require(name);for(int level:new LinkedHashSet<>(List.of(a.minLevel(),a.defaultLevel(),name.equals("LZMA")?6:a.maxLevel()))){
            var encoded=codec.encode("roundtrip",1,1000,2000,name,level,input);var result=codec.decode(encoded.wire());assertEquals(input,result.frames());assertEquals(name,result.envelope().get("algorithm").asText());assertEquals(level,result.envelope().get("level").asInt());
        }}
    }
    @Test void crcCorruptAndOversizedOrInvalidPacketsAreRejected()throws Exception{
        var p=(ObjectNode)mapper.readTree(codec.encode("x",0,0,1000,"DEFLATE",6,window()).wire());
        p.put("crc32","00000000");assertThrows(IllegalArgumentException.class,()->codec.decode(mapper.writeValueAsBytes(p)));
        p.put("rawBytes",WheelReplayCodec.MAX_RAW+1);assertThrows(IllegalArgumentException.class,()->codec.decode(mapper.writeValueAsBytes(p)));
        assertThrows(IllegalArgumentException.class,()->codec.validate("LZMA",9));assertThrows(IllegalArgumentException.class,()->codec.validate("GZIP",10));assertThrows(IllegalArgumentException.class,()->codec.validate("FAKE",1));
    }
    @Test void invalidSourceQualityIsRetainedAndNeverFabricated()throws Exception{
        var frames=window();var first=(ObjectNode)frames.get(0);((ObjectNode)first.get("status")).put("valid",false).put("age_ms",-1);
        assertEquals(first,codec.decode(codec.encode("invalid",0,0,1000,"GZIP",1,frames).wire()).frames().get(0));
        ((ObjectNode)first.get("status")).remove("gx");assertThrows(IllegalArgumentException.class,()->WheelCapture.validate(first.get("status")));
    }
    @Test void actualUdpPacingLiveLevelChangeAndStop()throws Exception{
        var service=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"sender","127.0.0.1",captures);service.open();
        try{
            service.configure(new WheelReplayService.Config("DEFLATE",6,"JSONL","FIXED30",false,false,"127.0.0.1",19031,"REPLAY","0.0.0.0",8008));
            service.start();Thread.sleep(2200);var first=service.status();assertTrue((long)first.get("decodedFrames")>=30);assertTrue((long)first.get("packetsReceived")>=1);
            service.configure(new WheelReplayService.Config("GZIP",3,"JSONL","FIXED30",false,false,"127.0.0.1",19031,"REPLAY","0.0.0.0",8008));
            Thread.sleep(1100);var second=service.status();assertEquals("GZIP",((JsonNode)second.get("lastPacket")).get("algorithm").asText());assertEquals(3,((JsonNode)second.get("lastPacket")).get("level").asInt());
            service.stop();Thread.sleep(1100);var end=service.status();assertEquals("STOPPED",end.get("phase"));assertEquals(end.get("inputAccepted"),end.get("decodedFrames"));assertEquals(0L,end.get("errors"));assertEquals("STREAM",transfers.get((String)end.get("runId")).packageKind());assertEquals(com.datacompress.control.domain.TaskState.COMPLETED,transfers.get((String)end.get("runId")).state());
        }finally{service.close();}
    }
    @Test void nativeStatusUdpUsesSameCompressionAndHonorsValidity()throws Exception{
        int port;try(var free=new java.net.DatagramSocket(0)){port=free.getLocalPort();}
        var service=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"sender","127.0.0.1",captures);service.open();
        try(var tx=new java.net.DatagramSocket()){
            service.configure(new WheelReplayService.Config("BZIP2",3,"JSONL","FIXED30",false,false,"127.0.0.1",19031,"LIVE_UDP","127.0.0.1",port));
            service.start();var rows=WheelCapture.load(mapper,"JSONL");
            for(int i=0;i<30;i++){byte[] b=mapper.writeValueAsBytes(rows.get(i).status());tx.send(new java.net.DatagramPacket(b,b.length,java.net.InetAddress.getLoopbackAddress(),port));}
            Thread.sleep(1200);var first=service.status();assertEquals(30L,first.get("inputAccepted"));assertEquals(30L,first.get("decodedFrames"));assertEquals("BZIP2",((JsonNode)first.get("lastPacket")).path("algorithm").asText());
            JsonNode latest=(JsonNode)first.get("latest");assertTrue(latest.get("captureUnixMs").isNull());assertEquals("LIVE_UDP",latest.get("origin").asText());
            byte[] duplicate=mapper.writeValueAsBytes(rows.get(29).status());tx.send(new java.net.DatagramPacket(duplicate,duplicate.length,java.net.InetAddress.getLoopbackAddress(),port));
            ObjectNode invalid=rows.get(29).status().deepCopy();invalid.put("seq",invalid.get("seq").asLong()+1).put("up_ms",invalid.get("up_ms").asLong()+33).put("valid",false).put("age_ms",-1);
            byte[] b=mapper.writeValueAsBytes(invalid);tx.send(new java.net.DatagramPacket(b,b.length,java.net.InetAddress.getLoopbackAddress(),port));Thread.sleep(1100);
            var end=service.status();assertEquals(31L,end.get("decodedFrames"));assertEquals(1L,end.get("sourceDuplicates"));assertEquals(false,end.get("sourceValid"));assertEquals(0L,end.get("errors"));
            service.stop();Thread.sleep(1100);
        }finally{service.close();}
    }

    @Test void automaticSharedStrategyRemoteAckAndOfflineRecords()throws Exception{
        var remote=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"receiver","127.0.0.1",captures);remote.open();
        var sender=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"sender","127.0.0.1",captures);sender.open();
        try{
            int port=(int)remote.status().get("receivePort");
            sender.configure(new WheelReplayService.Config("DEFLATE",6,"JSONL","FIXED30",false,true,"127.0.0.1",port,"REPLAY","0.0.0.0",8008,"AUTO"));
            sender.start();Thread.sleep(2300);String id=(String)sender.status().get("runId");
            var task=transfers.get(id);assertEquals("STREAM",task.packageKind());assertEquals(com.datacompress.control.domain.DataModality.NUMERIC_TIME_SERIES,task.recognition().modality());assertTrue(task.completedChunks()>0);assertTrue(((List<?>)transfers.realtimeDetails(id).get("profiles")).size()>=5);
            sender.stop();Thread.sleep(1200);assertEquals(sender.status().get("decodedFrames"),remote.status().get("decodedFrames"));assertEquals(com.datacompress.control.domain.TaskState.COMPLETED,transfers.get(id).state());
            java.io.ByteArrayOutputStream b=new java.io.ByteArrayOutputStream();recordings.zip("receiver",id,b);assertTrue(b.size()>500);
            boolean csv=false;try(var z=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(b.toByteArray()))){java.util.zip.ZipEntry e;while((e=z.getNextEntry())!=null)if(e.getName().equals("telemetry.csv")){String text=new String(z.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);assertTrue(text.lines().count()>30);csv=true;}}
            assertTrue(csv);
        }finally{sender.close();remote.close();}
    }

    @Test void failedReceiptNeverCompletesAndCannotUseFileTaskRetry()throws Exception{
        String id=UUID.randomUUID().toString();transfers.openRealtimeSession(id,"REPLAY","test","unreachable");
        byte[] raw=codec.window(id,window());
        var result=transfers.submitRealtimeWindow(id,0,raw,30,"MANUAL","GZIP",1,(a,b,c,d)->{throw new java.net.SocketTimeoutException("no receiver receipt");});
        assertThrows(java.util.concurrent.ExecutionException.class,()->result.get(5,java.util.concurrent.TimeUnit.SECONDS));
        var task=transfers.get(id);assertEquals(com.datacompress.control.domain.TaskState.FAILED,task.state());assertFalse(task.integrityPassed());assertEquals(0,task.completedChunks());assertTrue(task.retryCount()>=3);
        assertThrows(IllegalArgumentException.class,()->transfers.retry(id));
    }

    @Test void defaultsUseIndependentReceiverAndTargetCanChangeWhileRunning()throws Exception{
        var a=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"receiver","127.0.0.1",captures);a.open();
        var b=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"receiver","127.0.0.1",captures);b.open();
        var sender=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"sender","127.0.0.1",captures);sender.open();
        try{
            assertTrue(((WheelReplayService.Config)sender.status().get("config")).externalEnabled());
            int pa=(int)a.status().get("receivePort"),pb=(int)b.status().get("receivePort");
            sender.configure(new WheelReplayService.Config("GZIP",3,"JSONL","FIXED30",false,true,"127.0.0.1",pa,"REPLAY","0.0.0.0",8008));
            sender.start();Thread.sleep(1250);assertTrue((long)a.status().get("decodedFrames")>0);
            sender.configure(new WheelReplayService.Config("GZIP",3,"JSONL","FIXED30",false,true,"127.0.0.1",pb,"REPLAY","0.0.0.0",8008));
            Thread.sleep(1250);assertTrue((long)b.status().get("decodedFrames")>0);
            String id=(String)sender.status().get("runId");assertEquals("127.0.0.1:"+pb,transfers.realtimeDetails(id).get("target"));
            assertTrue((long)b.status().get("rawBytes")>0);assertTrue((long)b.status().get("udpBytes")>0);
            sender.stop();Thread.sleep(1100);assertEquals((long)sender.status().get("decodedFrames"),(long)a.status().get("decodedFrames")+(long)b.status().get("decodedFrames"));
        }finally{sender.close();a.close();b.close();}
    }

    @Test void uploadedCaptureUsesRealUdpAndCannotBeReplacedDuringReplay(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)throws Exception{
        var store=new WheelCaptureStore(mapper,directory.toString());
        var remote=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"receiver","127.0.0.1",store);remote.open();
        var sender=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"sender","127.0.0.1",store);sender.open();
        byte[] input;try(var in=getClass().getResourceAsStream("/capture-upload/native-status.ndjson")){input=in.readAllBytes();}
        try{
            var entry=sender.uploadCapture("new-capture.ndjson",input);assertEquals(90,entry.frames());
            int port=(int)remote.status().get("receivePort");
            sender.configure(new WheelReplayService.Config("GZIP",3,entry.id(),"CAPTURE_TIME",false,true,"127.0.0.1",port,"REPLAY","0.0.0.0",8008));
            assertThrows(IllegalArgumentException.class,sender::start);
            sender.configure(new WheelReplayService.Config("GZIP",3,entry.id(),"FIXED30",false,true,"127.0.0.1",port,"REPLAY","0.0.0.0",8008));
            sender.start();assertThrows(IllegalArgumentException.class,()->sender.uploadCapture("replacement.ndjson",input));
            long until=System.nanoTime()+6000000000L;
            while(!"COMPLETED".equals(sender.status().get("phase")) && System.nanoTime()<until)Thread.sleep(100);
            assertEquals("COMPLETED",sender.status().get("phase"));assertEquals(90L,remote.status().get("decodedFrames"));
            @SuppressWarnings("unchecked") var frames=(List<JsonNode>)remote.status().get("history");
            assertEquals(1000000,frames.get(0).path("status").path("seq").asInt());assertEquals(1000089,frames.get(89).path("status").path("seq").asInt());
            assertEquals(entry.id(),frames.get(0).path("captureId").asText());assertTrue(frames.get(0).path("captureUnixMs").isNull());
            assertEquals(90,((WheelCaptureStore.Entry)sender.status().get("sourceCapture")).frames());
        }finally{sender.close();remote.close();}
    }

    @Test void nativeDeviceUdpKeepsRawNewSchemaAndNoLegacyAliases(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)throws Exception{
        var store=new WheelCaptureStore(mapper,directory.toString());var receiver=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"receiver","127.0.0.1",store);receiver.open();
        var sender=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"sender","127.0.0.1",store);sender.open();
        int port;try(var free=new java.net.DatagramSocket(0)){port=free.getLocalPort();}
        List<WheelCapture.Row> rows;try(var in=getClass().getResourceAsStream("/native21/cubli_raw_20261208_234037.jsonl")){rows=WheelCapture.parse(mapper,"JSONL",in.readAllBytes()).rows();}
        try(var tx=new java.net.DatagramSocket()){
            sender.configure(new WheelReplayService.Config("GZIP",3,"JSONL","FIXED30",false,true,"127.0.0.1",(int)receiver.status().get("receivePort"),"LIVE_UDP","127.0.0.1",port));sender.start();
            for(int i=0;i<60;i++){byte[] original=rows.get(i).rawStatusJson().getBytes(java.nio.charset.StandardCharsets.UTF_8);tx.send(new java.net.DatagramPacket(original,original.length,java.net.InetAddress.getLoopbackAddress(),port));Thread.sleep(10);}
            Thread.sleep(400);sender.stop();long deadline=System.nanoTime()+5000000000L;while(!"STOPPED".equals(sender.status().get("phase")) && System.nanoTime()<deadline)Thread.sleep(50);
            assertEquals("STOPPED",sender.status().get("phase"));assertEquals(60L,receiver.status().get("decodedFrames"));
            @SuppressWarnings("unchecked") var received=(List<JsonNode>)receiver.status().get("history");
            for(int i=0;i<60;i++){assertEquals(rows.get(i).status(),received.get(i).get("status"));assertEquals(rows.get(i).rawStatusJson(),received.get(i).get("rawStatusJson").asText());}
        }finally{sender.close();receiver.close();}
    }
    @Test void closedUdpPortFailsWithReadableTargetAndNoFakeReceipt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)throws Exception{
        var store=new WheelCaptureStore(mapper,directory.toString());var sender=new WheelReplayService(mapper,registry,0,0,transfers,recordings,"sender","127.0.0.1",store);sender.open();int port;try(var free=new java.net.DatagramSocket(0)){port=free.getLocalPort();}
        try{
            sender.configure(new WheelReplayService.Config("DEFLATE",6,"JSONL","FIXED30",false,true,"127.0.0.1",port,"REPLAY","0.0.0.0",8008));sender.start();long deadline=System.nanoTime()+10000000000L;while(!"FAILED".equals(sender.status().get("phase")) && System.nanoTime()<deadline)Thread.sleep(100);
            var state=sender.status();assertEquals("FAILED",state.get("phase"));assertEquals(0L,state.get("decodedFrames"));assertEquals(0L,state.get("packetsReceived"));String error=(String)state.get("error");assertTrue(error.contains("127.0.0.1:"+port));assertFalse(error.contains("IllegalStateException"));
            try(var in=getClass().getResourceAsStream("/capture-upload/native-status.ndjson")){sender.uploadCapture("next.ndjson",in.readAllBytes());}assertEquals("IDLE",sender.status().get("phase"));assertEquals("",sender.status().get("error"));
        }finally{sender.close();}
    }

}
