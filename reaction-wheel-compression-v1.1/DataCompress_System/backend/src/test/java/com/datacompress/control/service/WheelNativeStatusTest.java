package com.datacompress.control.service;

import com.datacompress.control.algorithm.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class WheelNativeStatusTest {
    static final String INPUT="/native21/cubli_raw_20261208_234037.jsonl";
    static final String SHA="35dcdf27438a50d4744f6cf42331ad63841b9f1a98de810c0e0495b315fe6ab8";
    final ObjectMapper mapper=new ObjectMapper();
    byte[] bytes()throws IOException{try(var in=getClass().getResourceAsStream(INPUT)){return Objects.requireNonNull(in).readAllBytes();}}
    String hash(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    List<JsonNode> envelopes()throws IOException{List<JsonNode> out=new ArrayList<>();for(String line:new String(bytes(),StandardCharsets.UTF_8).split("\\R"))if(!line.isBlank())out.add(mapper.readTree(line));return out;}
    List<JsonNode> frames()throws Exception{
        var rows=WheelCapture.parse(mapper,"JSONL",bytes()).rows();List<JsonNode> frames=new ArrayList<>();
        for(int i=0;i<30;i++){var row=rows.get(i);ObjectNode frame=mapper.createObjectNode().put("ordinal",i).put("loopIndex",0).put("statusSchema",WheelCapture.statusSchema(row.status())).put("rawStatusJson",row.rawStatusJson());frame.set("status",row.status());frames.add(frame);}return frames;
    }
    @Test void completeUserCaptureKeepsAll2453RawPayloadsAndOriginalKeys()throws Exception{
        byte[] original=bytes();assertEquals(SHA,hash(original));var parsed=WheelCapture.parse(mapper,"JSONL",original);var raw=envelopes();
        assertEquals(2453,parsed.rows().size());assertEquals(81055,parsed.rows().get(2452).captureMs()-parsed.rows().get(0).captureMs());
        for(int i=0;i<2453;i++){
            var row=parsed.rows().get(i);assertEquals(raw.get(i).get("payload").asText(),row.rawStatusJson());
            assertArrayEquals(HexFormat.of().parseHex(raw.get(i).get("hex").asText()),row.rawStatusJson().getBytes(StandardCharsets.UTF_8));
            assertEquals(mapper.readTree(raw.get(i).get("payload").asText()),row.status());assertEquals(WheelCapture.CURRENT_KEYS,WheelCapture.signalKeys(row.status()));
            assertFalse(row.status().has("ax"));assertFalse(row.status().has("m1"));assertFalse(row.status().has("pid1"));
        }
        assertEquals(SHA,hash(original));assertEquals(24.64,parsed.rows().get(0).status().get("vbat").asDouble());
    }
    @Test void originalFileIsStoredByteForByteAndNewSchemaSurvivesRestart(@TempDir Path root)throws Exception{
        var store=new WheelCaptureStore(mapper,root.toString());var entry=store.upload("cubli_raw_20261208_234037.jsonl",bytes());store.select(entry.id());
        assertEquals(SHA,entry.sha256());assertEquals("cubli.status.native21",entry.statusSchema());assertEquals(2453,entry.frames());
        assertEquals(SHA,hash(Files.readAllBytes(root.resolve(entry.id().substring(7)).resolve("capture.bin"))));
        var restarted=new WheelCaptureStore(mapper,root.toString());assertEquals(entry.id(),restarted.selected());assertEquals("cubli.status.native21",restarted.describe(entry.id()).statusSchema());assertEquals(2453,restarted.load(entry.id()).rows().size());
    }
    @Test void allFiveCodecsPreserveNativeFieldsAndExactRawJsonText()throws Exception{
        var registry=new AlgorithmRegistry(List.of(new DeflateAlgorithm(),new GzipAlgorithm(),new Bzip2Algorithm(),new LzmaAlgorithm(),new NoneAlgorithm()));var codec=new WheelReplayCodec(mapper,registry);var frames=frames();
        for(String name:WheelReplayCodec.ALGORITHMS){int level=registry.require(name).defaultLevel();assertEquals(frames,codec.decode(codec.encode("native",0,0,1000,name,level,frames).wire()).frames(),name);}
        ((ObjectNode)frames.get(0)).put("rawStatusJson",((ObjectNode)frames.get(0).get("status")).deepCopy().put("vbat",99).toString());
        assertThrows(IllegalArgumentException.class,()->codec.decode(codec.encode("native",1,0,1000,"DEFLATE",6,frames).wire()));
    }
    @Test void csvUsesNativeColumnsAndJsonlRetainsTheRawPayload(@TempDir Path root)throws Exception{
        String run=UUID.randomUUID().toString();var recordings=new WheelRecordingService(mapper,root.toString());var frame=frames().get(0);
        try{
            recordings.begin("sender",run);recordings.source(run,frame);ByteArrayOutputStream archive=new ByteArrayOutputStream();recordings.zip("sender",run,archive);
            Map<String,String> files=new HashMap<>();try(var zip=new ZipInputStream(new ByteArrayInputStream(archive.toByteArray()))){ZipEntry e;while((e=zip.getNextEntry())!=null)files.put(e.getName(),new String(zip.readAllBytes(),StandardCharsets.UTF_8));}
            String[] header=files.get("telemetry.csv").lines().findFirst().orElseThrow().split(",");assertEquals(WheelCapture.CURRENT_KEYS,Arrays.asList(Arrays.copyOfRange(header,10,26)));assertTrue(Arrays.asList(header).contains("type"));assertFalse(Arrays.asList(header).contains("ax"));
            assertEquals(frame.get("rawStatusJson"),mapper.readTree(files.get("source-frames.jsonl")).get("rawStatusJson"));
        }finally{recordings.close();}
    }
    @Test void malformedNewFieldsAndMixedOldNewRecordsAreRejected()throws Exception{
        var rows=WheelCapture.parse(mapper,"JSONL",bytes()).rows();ObjectNode bad=(ObjectNode)rows.get(0).status().deepCopy();bad.put("vbat","24.6");assertThrows(IllegalArgumentException.class,()->WheelCapture.validate(bad));
        String mixed=rows.get(0).rawStatusJson()+"\n"+WheelCapture.load(mapper,"JSONL").get(0).rawStatusJson();assertTrue(assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,"JSONL",mixed.getBytes(StandardCharsets.UTF_8))).getMessage().contains("不能混用"));
    }
    @Test void nestedWorkerErrorsKeepTheActionableMessage(){
        var link=new WheelLinkException("UDP目标 127.0.0.1:19031 不可达。",new java.net.PortUnreachableException());
        assertEquals(link.getMessage(),WheelLinkException.describe(new IllegalStateException(new java.util.concurrent.CompletionException(link))));
        assertEquals(link.getMessage(),WheelLinkException.describe(new IllegalStateException(new IllegalStateException(link.getMessage()))));
    }
}
