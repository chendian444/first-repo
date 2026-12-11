package com.datacompress.control.service;

import com.datacompress.control.algorithm.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class WheelFinalStatusTest {
    final ObjectMapper mapper=new ObjectMapper();
    static final String INPUT="/final21/cubli_raw_20261210_222513.jsonl", CSV="/final21/cubli_20261210_222618.csv";
    byte[] resource(String name)throws IOException{try(var in=getClass().getResourceAsStream(name)){return Objects.requireNonNull(in).readAllBytes();}}
    String hash(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    List<WheelCapture.Row> rows()throws IOException{return WheelCapture.parse(mapper,"JSONL",resource(INPUT)).rows();}
    ObjectNode frame(WheelCapture.Row row,int i){var f=mapper.createObjectNode().put("ordinal",i).put("loopIndex",0).put("statusSchema","cubli.status.final21").put("rawStatusJson",row.rawStatusJson());f.set("status",row.status());return f;}

    @Test void completeFinalCaptureKeepsEveryOriginalFieldAndRawText()throws Exception{
        byte[] original=resource(INPUT);assertEquals("42b430a0b80307e8e80bbc76bda70aedc2defb032a03dd5c233bfef13385889f",hash(original));
        var rows=rows();assertEquals(2952,rows.size());assertEquals(97603,rows.get(2951).captureMs()-rows.get(0).captureMs());String[] lines=new String(original,StandardCharsets.UTF_8).split("\\R");
        for(int i=0;i<rows.size();i++){
            JsonNode record=mapper.readTree(lines[i]);var row=rows.get(i);assertEquals(record.get("payload").asText(),row.rawStatusJson());assertArrayEquals(HexFormat.of().parseHex(record.get("hex").asText()),row.rawStatusJson().getBytes(StandardCharsets.UTF_8));assertEquals(WheelCapture.FINAL_KEYS,WheelCapture.signalKeys(row.status()));assertEquals("cubli.status.final21",WheelCapture.statusSchema(row.status()));assertFalse(row.status().has("angx"));assertFalse(row.status().has("trim"));
        }
    }
    @Test void providedCsvOverlaps667StatusMessagesWithoutSensorValueDifferences()throws Exception{
        assertEquals("dc6b6f211184e656255ebb1b3df0857db6e75de6ef01480b94657ab3f9f30ed5",hash(resource(CSV)));
        Map<Long,WheelCapture.Row> bySeq=new HashMap<>();rows().forEach(r->bySeq.put(r.status().get("seq").asLong(),r));
        var csv=new String(resource(CSV),StandardCharsets.UTF_8).replace("\ufeff","").lines().toList();String[] header=csv.get(0).split(",");assertEquals(668,csv.size());
        for(String line:csv.subList(1,csv.size())){
            String[] values=line.split(",",-1);Map<String,String> record=new HashMap<>();for(int i=0;i<header.length;i++)record.put(header[i],values[i]);var original=bySeq.get(Long.parseLong(record.get("seq")));assertNotNull(original);
            for(String key:header){if(key.equals("iso_time")||key.equals("ts_ms"))continue;if(key.equals("valid"))assertEquals("1".equals(record.get(key)),original.status().get(key).asBoolean());else assertEquals(Double.parseDouble(record.get(key)),original.status().get(key).asDouble());}
            long delta=Long.parseLong(record.get("ts_ms"))-original.captureMs();assertTrue(delta>=-2 && delta<=0);
        }
    }
    @Test void commandCodesMapEndpointsZeroHalfRangesAndFractionalValues(){
        for(int axis=1;axis<=3;axis++){
            double max=axis==2?180:6.5;assertEquals(-max,WheelAttitudeCommand.degrees(-127,axis));assertEquals(0.0,WheelAttitudeCommand.degrees(0,axis));assertEquals(max,WheelAttitudeCommand.degrees(128,axis));assertEquals(-max/2,WheelAttitudeCommand.degrees(-63.5,axis));assertEquals(max/2,WheelAttitudeCommand.degrees(64,axis));
        }
        assertEquals(2.903671875,WheelAttitudeCommand.degrees(57.18,3),1e-12);assertEquals(2.38443359375,WheelAttitudeCommand.degrees(46.955,3),1e-12);
    }
    @Test void outOfRangeCodesAreNotClampedOrTreatedAsPhysicalAngles(){
        for(double value:new double[]{-127.001,128.001,Double.NaN,Double.POSITIVE_INFINITY})assertNull(WheelAttitudeCommand.degrees(value,1));assertThrows(IllegalArgumentException.class,()->WheelAttitudeCommand.degrees(0,4));
    }
    @Test void fiveAlgorithmsPreserveTheFinalStatusProtocolAndExactPayloadText()throws Exception{
        var registry=new AlgorithmRegistry(List.of(new DeflateAlgorithm(),new GzipAlgorithm(),new Bzip2Algorithm(),new LzmaAlgorithm(),new NoneAlgorithm()));var codec=new WheelReplayCodec(mapper,registry);List<JsonNode> frames=new ArrayList<>();var rows=rows();for(int i=0;i<30;i++)frames.add(frame(rows.get(i),i));
        for(String name:WheelReplayCodec.ALGORITHMS)assertEquals(frames,codec.decode(codec.encode("final",0,0,1000,name,registry.require(name).defaultLevel(),frames).wire()).frames());
    }
    @Test void uploadAndStoreRestartPreserveFinalFileBytesAndSchema(@TempDir Path root)throws Exception{
        var store=new WheelCaptureStore(mapper,root.toString());var entry=store.upload("final.jsonl",resource(INPUT));store.select(entry.id());assertEquals("cubli.status.final21",entry.statusSchema());assertEquals(2952,entry.frames());assertArrayEquals(resource(INPUT),Files.readAllBytes(root.resolve(entry.id().substring(7)).resolve("capture.bin")));
        var restarted=new WheelCaptureStore(mapper,root.toString());assertEquals(entry.id(),restarted.selected());assertEquals(2952,restarted.load(entry.id()).rows().size());
    }
    @Test void csvKeepsRawCodesAndAddsSeparateDegreesWithSafeHeaderReopening(@TempDir Path root)throws Exception{
        var original=rows().stream().filter(r->r.status().get("cmd3").asDouble()>40).findFirst().orElseThrow();String run=UUID.randomUUID().toString();var first=new WheelRecordingService(mapper,root.toString());
        first.begin("sender",run);first.source(run,frame(original,0));first.close();var reopened=new WheelRecordingService(mapper,root.toString());
        ObjectNode bad=original.status().deepCopy();bad.put("cmd1",129.25);WheelCapture.validate(bad);var f=frame(new WheelCapture.Row(original.captureMs(),bad,bad.toString()),1);reopened.source(run,f);reopened.close();
        var lines=Files.readAllLines(root.resolve("sender").resolve(run).resolve("telemetry.csv"));assertEquals(3,lines.size());var headers=Arrays.asList(lines.get(0).split(","));assertEquals(WheelCapture.FINAL_KEYS,headers.subList(10,26));assertEquals(List.of("cmd1_deg","cmd2_deg","cmd3_deg","cmd_code_valid"),headers.subList(26,30));
        var valid=lines.get(1).split(",",-1);assertEquals(original.status().get("cmd3").asDouble(),Double.parseDouble(valid[headers.indexOf("cmd3")]));assertEquals(WheelAttitudeCommand.degrees(original.status().get("cmd3").asDouble(),3),Double.parseDouble(valid[headers.indexOf("cmd3_deg")]));assertEquals("true",valid[29]);
        var invalid=lines.get(2).split(",",-1);assertEquals("129.25",invalid[headers.indexOf("cmd1")]);assertEquals("",invalid[26]);assertEquals("false",invalid[29]);
    }
}
