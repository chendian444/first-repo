package com.datacompress.control.service;
import com.datacompress.control.algorithm.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class WheelReplayTest {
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
        var service=new WheelReplayService(mapper,registry,0,0);service.open();
        try{
            service.start();Thread.sleep(2200);var first=service.status();assertTrue((long)first.get("decodedFrames")>=30);assertTrue((long)first.get("packetsReceived")>=1);
            service.configure(new WheelReplayService.Config("GZIP",3,"JSONL","FIXED30",false,false,"127.0.0.1",19022,"REPLAY","0.0.0.0",8008));
            Thread.sleep(1100);var second=service.status();assertEquals("GZIP",((JsonNode)second.get("lastPacket")).get("algorithm").asText());assertEquals(3,((JsonNode)second.get("lastPacket")).get("level").asInt());
            service.stop();Thread.sleep(1100);var end=service.status();assertEquals("STOPPED",end.get("phase"));assertEquals(end.get("inputAccepted"),end.get("decodedFrames"));assertEquals(0L,end.get("errors"));
        }finally{service.close();}
    }
    @Test void nativeStatusUdpUsesSameCompressionAndHonorsValidity()throws Exception{
        int port;try(var free=new java.net.DatagramSocket(0)){port=free.getLocalPort();}
        var service=new WheelReplayService(mapper,registry,0,0);service.open();
        try(var tx=new java.net.DatagramSocket()){
            service.configure(new WheelReplayService.Config("BZIP2",3,"JSONL","FIXED30",false,false,"127.0.0.1",19022,"LIVE_UDP","127.0.0.1",port));
            service.start();var rows=WheelCapture.load(mapper,"JSONL");
            for(int i=0;i<30;i++){byte[] b=mapper.writeValueAsBytes(rows.get(i).status());tx.send(new java.net.DatagramPacket(b,b.length,java.net.InetAddress.getLoopbackAddress(),port));}
            Thread.sleep(1200);var first=service.status();assertEquals(30L,first.get("inputAccepted"));assertEquals(30L,first.get("decodedFrames"));assertEquals("BZIP2",((JsonNode)first.get("lastPacket")).path("algorithm").asText());
            JsonNode latest=(JsonNode)first.get("latest");assertTrue(latest.get("captureUnixMs").isNull());assertEquals("LIVE_UDP",latest.get("origin").asText());
            byte[] duplicate=mapper.writeValueAsBytes(rows.get(29).status());tx.send(new java.net.DatagramPacket(duplicate,duplicate.length,java.net.InetAddress.getLoopbackAddress(),port));
            ObjectNode invalid=rows.get(29).status().deepCopy();invalid.put("seq",invalid.get("seq").asLong()+1).put("up_ms",invalid.get("up_ms").asLong()+33).put("valid",false).put("age_ms",-1);
            byte[] b=mapper.writeValueAsBytes(invalid);tx.send(new java.net.DatagramPacket(b,b.length,java.net.InetAddress.getLoopbackAddress(),port));Thread.sleep(1100);
            var end=service.status();assertEquals(31L,end.get("decodedFrames"));assertEquals(1L,end.get("sourceDuplicates"));assertEquals(false,end.get("sourceValid"));assertEquals(0L,end.get("errors"));
            service.stop();
        }finally{service.close();}
    }

}
