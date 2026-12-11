package com.datacompress.control.service;

import com.datacompress.control.algorithm.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.tukaani.xz.XZInputStream;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Real selectable compression, with bounded decoding and CRC over the entire window. */
public final class WheelReplayCodec {
    public static final int MAX_RAW=262144,MAX_WIRE=60000;
    public static final List<String> ALGORITHMS=List.of("DEFLATE","GZIP","BZIP2","LZMA","NONE");
    private final ObjectMapper mapper;private final AlgorithmRegistry registry;
    public WheelReplayCodec(ObjectMapper mapper,AlgorithmRegistry registry){this.mapper=mapper;this.registry=registry;}
    public void validate(String name,int level){
        if(!ALGORITHMS.contains(name))throw new IllegalArgumentException("不支持的实时遥测算法");
        var a=registry.require(name);
        if(level<a.minLevel() || level>a.maxLevel())throw new IllegalArgumentException("压缩等级超出算法范围");
        if(name.equals("LZMA") && level>6)throw new IllegalArgumentException("LZMA实时窗口限制0~6级，避免高等级内存峰值");
    }
    public record Encoded(byte[] wire,int rawBytes,int compressedBytes,long compressNanos){}
    public Encoded encode(String run,long seq,long startMs,long endMs,String algorithm,int level,List<JsonNode> frames) throws Exception {
        validate(algorithm,level);
        byte[] raw=window(run,frames);
        long t=System.nanoTime();byte[] compressed=registry.require(algorithm).compress(raw,level);long duration=System.nanoTime()-t;
        return wrap(run,seq,startMs,endMs,algorithm,level,frames.size(),raw,compressed,duration);
    }
    public byte[] window(String run,List<JsonNode> frames)throws Exception {
        ObjectNode body=mapper.createObjectNode().put("schema","cubli.tm.window.v2").put("runId",run);ArrayNode a=body.putArray("frames");frames.forEach(a::add);byte[] raw=mapper.writeValueAsBytes(body);
        if(raw.length>MAX_RAW || frames.size()>256)throw new IllegalArgumentException("窗口过大");return raw;
    }
    public Encoded wrap(String run,long seq,long startMs,long endMs,String algorithm,int level,int sampleCount,byte[] raw,byte[] compressed,long duration)throws Exception {
        validate(algorithm,level);
        CRC32 crc=new CRC32();crc.update(raw);
        ObjectNode p=mapper.createObjectNode().put("type","cubli.telemetry").put("version",2).put("schema","cubli.tm.window.v2").put("runId",run)
            .put("packetSeq",seq).put("windowStartUnixMs",startMs).put("windowEndUnixMs",endMs).put("sampleCount",sampleCount)
            .put("algorithm",algorithm).put("level",level).put("encoding","base64").put("rawBytes",raw.length).put("compressedBytes",compressed.length)
            .put("crc32",String.format("%08x",crc.getValue())).put("payload",Base64.getEncoder().encodeToString(compressed));
        byte[] wire=mapper.writeValueAsBytes(p);if(wire.length>MAX_WIRE)throw new IllegalArgumentException("UDP包超过60000字节");
        return new Encoded(wire,raw.length,compressed.length,duration);
    }
    public record Decoded(JsonNode envelope,List<JsonNode> frames,byte[] raw,double decompressionMillis){}
    public Decoded decode(byte[] wire) throws Exception {
        if(wire.length<2 || wire.length>MAX_WIRE)throw new IllegalArgumentException("UDP大小无效");
        JsonNode p=mapper.readTree(wire);
        if(!p.isObject() || !"cubli.telemetry".equals(p.path("type").asText()) || p.path("version").asInt()!=2 || !"cubli.tm.window.v2".equals(p.path("schema").asText()) || !"base64".equals(p.path("encoding").asText()))throw new IllegalArgumentException("遥测包版本无效");
        String algorithm=p.path("algorithm").asText();validate(algorithm,p.path("level").asInt(-1));
        if(!p.path("rawBytes").isIntegralNumber() || p.get("rawBytes").asLong()<0 || p.get("rawBytes").asLong()>MAX_RAW)throw new IllegalArgumentException("解压长度超限");
        byte[] compressed=Base64.getDecoder().decode(p.path("payload").asText());if(compressed.length!=p.path("compressedBytes").asInt(-1))throw new IllegalArgumentException("压缩长度不符");
        long d0=System.nanoTime();
        InputStream source=new ByteArrayInputStream(compressed);
        InputStream decoder=switch(algorithm){case "DEFLATE" -> new InflaterInputStream(source);case "GZIP" -> new GZIPInputStream(source);case "BZIP2" -> new BZip2CompressorInputStream(source);case "LZMA" -> new XZInputStream(source,131072);default -> source;};
        byte[] raw;try(decoder){raw=decoder.readNBytes(MAX_RAW+1);}
        if(raw.length>MAX_RAW || raw.length!=p.get("rawBytes").asInt())throw new IllegalArgumentException("解压长度不符");
        CRC32 crc=new CRC32();crc.update(raw);if(!String.format("%08x",crc.getValue()).equals(p.path("crc32").asText()))throw new IllegalArgumentException("CRC32不符");
        JsonNode body=mapper.readTree(raw),frames=body.path("frames");
        if(!"cubli.tm.window.v2".equals(body.path("schema").asText()) || !body.path("runId").equals(p.path("runId")) || !frames.isArray() || frames.size()>256 || frames.size()!=p.path("sampleCount").asInt(-1))throw new IllegalArgumentException("窗口结构不符");
        List<JsonNode> out=new ArrayList<>();
        for(JsonNode frame:frames){
            WheelCapture.validate(frame.path("status"));
            if(frame.has("statusSchema") && !WheelCapture.statusSchema(frame.path("status")).equals(frame.path("statusSchema").asText()))throw new IllegalArgumentException("遥测字段布局标记不符");
            if(frame.has("rawStatusJson") && (!frame.get("rawStatusJson").isTextual() || !WheelCapture.readStatus(mapper,frame.get("rawStatusJson").asText().getBytes(java.nio.charset.StandardCharsets.UTF_8)).equals(frame.get("status"))))throw new IllegalArgumentException("原始遥测JSON与解析字段不一致");
            if(!frame.path("ordinal").isIntegralNumber() || !frame.path("loopIndex").isIntegralNumber())throw new IllegalArgumentException("缺少源编号");out.add(frame);
        }
        return new Decoded(p,List.copyOf(out),raw,(System.nanoTime()-d0)/1e6);
    }
}
