package com.datacompress.control.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class WheelCaptureTest {
    final ObjectMapper mapper=new ObjectMapper();
    byte[] fixture(String name)throws IOException{try(var in=getClass().getResourceAsStream("/capture-upload/"+name)){return Objects.requireNonNull(in).readAllBytes();}}
    List<JsonNode> expected()throws IOException{List<JsonNode> nodes=new ArrayList<>();mapper.readTree(fixture("expected.json")).forEach(nodes::add);return nodes;}

    @Test void importedConsoleNativeOfflinePcapAndPcapngKeepEveryStatusField()throws Exception{
        var truth=expected();
        for(String file:List.of("console-capture.jsonl","native-status.ndjson","offline-wrapped.jsonl","mixed-traffic.pcap","wireshark-traffic.pcapng")){
            String format=file.endsWith("pcapng")?"PCAPNG":file.endsWith("pcap")?"PCAP":"JSONL";
            var parsed=WheelCapture.parse(mapper,format,fixture(file));
            assertEquals(truth,parsed.rows().stream().map(WheelCapture.Row::status).toList(),file);
            assertEquals(!file.endsWith("ndjson"),parsed.hasCaptureTime(),file);
            assertEquals(format.startsWith("PCAP")?2:0,parsed.skippedPackets(),file);
            if(parsed.hasCaptureTime())for(int i=0;i<90;i++)assertEquals(1796788800000L+i*33,parsed.rows().get(i).captureMs(),file+" #"+i);
        }
    }
    @Test void classicPcapSupportsBothByteOrdersAndNanoseconds()throws Exception{
        byte[] source=fixture("mixed-traffic.pcap");var truth=expected();
        for(ByteOrder order:List.of(ByteOrder.BIG_ENDIAN,ByteOrder.LITTLE_ENDIAN))for(boolean nano:List.of(false,true)){
            ByteBuffer input=ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN),output=ByteBuffer.allocate(source.length).order(order);
            output.putInt(nano?0xa1b23c4d:0xa1b2c3d4).putShort((short)2).putShort((short)4).putInt(0).putInt(0).putInt(65535).putInt(1);input.position(24);
            while(input.hasRemaining()){
                int sec=input.getInt(),fraction=input.getInt(),length=input.getInt(),original=input.getInt();
                output.putInt(sec).putInt(nano?fraction*1000:fraction).putInt(length).putInt(original);byte[] frame=new byte[length];input.get(frame);output.put(frame);
            }
            var parsed=WheelCapture.parse(mapper,"PCAP",output.array());assertEquals(truth,parsed.rows().stream().map(WheelCapture.Row::status).toList());assertEquals(1796788802937L,parsed.rows().get(89).captureMs());
        }
    }
    @Test void vlanRawAndLinuxCookedLinksAreDecoded()throws Exception{
        JsonNode status=expected().get(0);byte[] payload=mapper.writeValueAsBytes(status);
        ByteBuffer ip=ByteBuffer.allocate(28+payload.length).order(ByteOrder.BIG_ENDIAN);ip.put((byte)0x45).put((byte)0).putShort((short)ip.capacity()).putInt(0).put((byte)64).put((byte)17).putShort((short)0).putInt(0).putInt(0).putShort((short)8889).putShort((short)8008).putShort((short)(8+payload.length)).putShort((short)0).put(payload);
        for(int link:List.of(1,101,228,113,276,0,108)){
            int header=link==1?18:link==113?16:link==276?20:link==0||link==108?4:0;byte[] frame=new byte[header+ip.capacity()];System.arraycopy(ip.array(),0,frame,header,ip.capacity());
            ByteBuffer bytes=ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN);
            if(link==1){bytes.putShort(12,(short)0x8100);bytes.putShort(16,(short)0x0800);}if(link==113)bytes.putShort(14,(short)0x0800);if(link==276)bytes.putShort(0,(short)0x0800);
            ByteBuffer pcap=ByteBuffer.allocate(40+frame.length).order(ByteOrder.LITTLE_ENDIAN);pcap.putInt(0xa1b2c3d4).putShort((short)2).putShort((short)4).putInt(0).putInt(0).putInt(65535).putInt(link).putInt(100).putInt(0).putInt(frame.length).putInt(frame.length).put(frame);
            assertEquals(status,WheelCapture.parse(mapper,"PCAP",pcap.array()).rows().get(0).status(),"link="+link);
        }
    }
    @Test void badJsonFieldTypesDuplicatesTrailingDataAndCaptureChecksumsAreRejected()throws Exception{
        String nativeLine=new String(fixture("native-status.ndjson"),StandardCharsets.UTF_8).lines().findFirst().orElseThrow();
        for(String line:List.of(nativeLine+" {}",nativeLine.replace("\"seq\":1000000","\"seq\":1,\"seq\":2"),nativeLine.replace("\"seq\":1000000","\"seq\":18446744073709551616"),nativeLine.replace("\"valid\":true","\"valid\":1"))){
            var e=assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,"JSONL",line.getBytes(StandardCharsets.UTF_8)));assertTrue(e.getMessage().contains("第1行"));
        }
        ObjectNode envelope=(ObjectNode)mapper.readTree(new String(fixture("console-capture.jsonl"),StandardCharsets.UTF_8).lines().findFirst().orElseThrow());
        envelope.put("hex","00");assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,"JSONL",mapper.writeValueAsBytes(envelope)));
        envelope.remove("hex");envelope.put("len",1);assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,"JSONL",mapper.writeValueAsBytes(envelope)));
        assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,"JSONL",new byte[]{(byte)0xff}));
    }
    @Test void truncatedNetworkCapturesEmptyFilesAndBackwardTimestampsAreRejected()throws Exception{
        for(String name:List.of("mixed-traffic.pcap","wireshark-traffic.pcapng")){
            byte[] bytes=fixture(name),truncated=Arrays.copyOf(bytes,bytes.length-1);String format=name.endsWith("pcapng")?"PCAPNG":"PCAP";
            assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,format,truncated));
        }
        assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,"JSONL",new byte[0]));
        assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,"JSONL","{\"type\":\"pong\"}".getBytes(StandardCharsets.UTF_8)));
        String[] lines=new String(fixture("console-capture.jsonl"),StandardCharsets.UTF_8).split("\n");
        byte[] backwards=(lines[1]+"\n"+lines[0]).getBytes(StandardCharsets.UTF_8);
        assertTrue(assertThrows(IllegalArgumentException.class,()->WheelCapture.parse(mapper,"JSONL",backwards)).getMessage().contains("时间戳倒退"));
    }
    @Test void uploadsAndSelectionSurviveStoreRestartAndDuplicateNamesStaySeparate(@TempDir Path dir)throws Exception{
        var store=new WheelCaptureStore(mapper,dir.toString());
        var a=store.upload("C:\\采集\\新抓包.jsonl",fixture("console-capture.jsonl"));
        var b=store.upload("../../新抓包.jsonl",fixture("native-status.ndjson"));
        assertEquals("新抓包.jsonl",a.name());assertEquals(a.name(),b.name());assertNotEquals(a.id(),b.id());
        store.select(b.id());var restarted=new WheelCaptureStore(mapper,dir.toString());
        assertEquals(b.id(),restarted.selected());assertEquals(4,restarted.list().size());
        assertEquals(expected(),restarted.load(b.id()).rows().stream().map(WheelCapture.Row::status).toList());
        assertThrows(IllegalArgumentException.class,()->store.upload("bad.jsonl","bad".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class,()->store.upload("x.txt",fixture("native-status.ndjson")));
        assertEquals(b.id(),store.selected());assertEquals(4,store.list().size());
        try(var paths=Files.list(dir)){assertFalse(paths.anyMatch(p->p.getFileName().toString().startsWith(".import-")));}
    }
    @Test void storedFileCorruptionIsDetectedBeforeReplay(@TempDir Path dir)throws Exception{
        var store=new WheelCaptureStore(mapper,dir.toString());var entry=store.upload("capture.pcap",fixture("mixed-traffic.pcap"));
        Files.write(dir.resolve(entry.id().substring(7)).resolve("capture.bin"),new byte[]{1});
        var restarted=new WheelCaptureStore(mapper,dir.toString());
        assertTrue(assertThrows(IllegalArgumentException.class,()->restarted.load(entry.id())).getMessage().contains("校验失败"));
    }
}
