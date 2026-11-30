package com.datacompress.control.service;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** The original capture is an input to paced replay, never an output artifact. */
public final class WheelCapture {
    public static final List<String> KEYS=List.of("gx","gy","gz","ax","ay","m1","m2","m3","iq1","iq2","iq3","pid1","pid2","pid3","rcx","rcy");
    public record Row(long captureMs, JsonNode status) {}
    public static void validate(JsonNode d) {
        if(d==null || !d.isObject() || d.size()!=21 || !"status".equals(d.path("type").asText()))throw new IllegalArgumentException("需要原始21字段status JSON");
        for(String k:List.of("seq","up_ms","age_ms"))if(!d.path(k).isIntegralNumber())throw new IllegalArgumentException("状态计数需为整数");
        for(String k:List.of("seq","up_ms"))if(d.get(k).asLong()<0 || d.get(k).asLong()>0xffffffffL)throw new IllegalArgumentException("需要uint32");
        if(!d.path("valid").isBoolean() || d.get("age_ms").asLong() < -1 || d.get("age_ms").asLong()>Integer.MAX_VALUE)throw new IllegalArgumentException("无效valid/age");
        if(d.get("valid").asBoolean() && d.get("age_ms").asLong()<0)throw new IllegalArgumentException("有效帧age必须非负");
        for(String k:KEYS)if(!d.path(k).isNumber() || !Double.isFinite(d.get(k).asDouble()) || Math.abs(d.get(k).asDouble())>Float.MAX_VALUE)throw new IllegalArgumentException("无效通道数值 "+k);
    }
    public static List<Row> load(ObjectMapper mapper,String format) throws IOException {
        if(!List.of("JSONL","PCAP").contains(format))throw new IllegalArgumentException("抓包只能选择JSONL/PCAP");
        String resource="/wheel-capture/capture."+format.toLowerCase(Locale.ROOT);
        try(InputStream input=WheelCapture.class.getResourceAsStream(resource)) {
            if(input==null)throw new IOException("缺少随包抓包资源");
            byte[] bytes=input.readAllBytes();List<Row> rows=new ArrayList<>();
            if(format.equals("JSONL")) {
                for(String line:new String(bytes,StandardCharsets.UTF_8).split("\\R"))if(!line.isBlank()) {
                    JsonNode r=mapper.readTree(line);byte[] raw=HexFormat.of().parseHex(r.get("hex").asText());
                    if(raw.length!=r.get("len").asInt() || !Arrays.equals(raw,r.get("payload").asText().getBytes(StandardCharsets.UTF_8)))throw new IOException("录包hex/payload不一致");
                    JsonNode d=mapper.readTree(raw);validate(d);rows.add(new Row(r.get("t_ms").asLong(),d));
                }
            } else {
                ByteBuffer b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
                if(b.remaining()<24 || b.getInt()!=0xa1b2c3d4 || b.getShort()!=2 || b.getShort()!=4)throw new IOException("仅支持小端微秒经典PCAP");
                b.position(20);if(b.getInt()!=1)throw new IOException("仅支持Ethernet PCAP");
                while(b.hasRemaining()) {
                    if(b.remaining()<16)throw new IOException("截断PCAP记录");
                    long sec=Integer.toUnsignedLong(b.getInt()),micro=Integer.toUnsignedLong(b.getInt());int size=b.getInt(),original=b.getInt();
                    if(size<42 || size!=original || size>b.remaining())throw new IOException("截断PCAP包");
                    byte[] f=new byte[size];b.get(f);
                    ByteBuffer p=ByteBuffer.wrap(f).order(ByteOrder.BIG_ENDIAN);
                    if(p.getShort(12)!=(short)0x0800 || f[23]!=17)continue;
                    int ihl=(f[14]&15)*4,total=Short.toUnsignedInt(p.getShort(16));
                    if(ihl<20 || total<ihl+8 || 14+total>size || (p.getShort(20)&0x3fff)!=0)throw new IOException("不支持IP分片/无效IPv4");
                    int udp=14+ihl,len=Short.toUnsignedInt(p.getShort(udp+4));if(len<8 || len!=total-ihl)throw new IOException("UDP长度不符");
                    JsonNode d=mapper.readTree(Arrays.copyOfRange(f,udp+8,udp+len));validate(d);rows.add(new Row(sec*1000+micro/1000,d));
                }
            }
            if(rows.isEmpty())throw new IOException("空抓包");return List.copyOf(rows);
        }
    }
}
