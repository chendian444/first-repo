package com.datacompress.control.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.math.BigInteger;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

/** Decode captured status messages without changing their 21 source fields. */
public final class WheelCapture {
    public static final int MAX_BYTES=64*1024*1024, MAX_FRAMES=100000;
    public static final List<String> KEYS=List.of("gx","gy","gz","ax","ay","m1","m2","m3","iq1","iq2","iq3","pid1","pid2","pid3","rcx","rcy");
    public static final List<String> CURRENT_KEYS=List.of("gx","gy","gz","angx","angy","vq1","vq2","vq3","iq1","iq2","iq3","spdx","spdy","spdz","trim","vbat");
    public static final List<String> FINAL_KEYS=List.of("gx","gy","gz","rpm1","rpm2","rpm3","iq1","iq2","iq3","vq1","vq2","vq3","cmd1","cmd2","cmd3","vbat");
    public record Row(long captureMs, JsonNode status, String rawStatusJson) {}
    public static List<String> signalKeys(JsonNode d) {
        for(List<String> keys:List.of(KEYS,CURRENT_KEYS,FINAL_KEYS))if(d!=null && d.isObject() && d.size()==21 && d.hasNonNull("type") && d.has("seq") && d.has("up_ms") && d.has("age_ms") && d.has("valid") && keys.stream().allMatch(d::has))return keys;
        throw new IllegalArgumentException("不支持的status字段布局，需要完整旧版、20261208版或最终版21字段；不会补零或改名");
    }
    public static String statusSchema(JsonNode d){
        var keys=signalKeys(d);return keys.equals(FINAL_KEYS)?"cubli.status.final21":keys.equals(CURRENT_KEYS)?"cubli.status.native21":"cubli.status.legacy21";
    }
    public static JsonNode readStatus(ObjectMapper mapper,byte[] bytes)throws IOException {
        JsonNode d=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readTree(bytes);validate(d);return d;
    }
    public record Parsed(List<Row> rows, int skippedPackets, boolean hasCaptureTime) {}
    private record NetworkInterface(int link, BigInteger ticksPerSecond, long offsetSeconds) {}

    public static void validate(JsonNode d) {
        if(d==null || !d.isObject() || d.size()!=21 || !"status".equals(d.path("type").asText()))throw new IllegalArgumentException("需要原始21字段status JSON");
        for(String k:List.of("seq","up_ms","age_ms"))if(!d.path(k).isIntegralNumber() || !d.get(k).canConvertToLong())throw new IllegalArgumentException("状态计数需为整数");
        for(String k:List.of("seq","up_ms"))if(d.get(k).asLong()<0 || d.get(k).asLong()>0xffffffffL)throw new IllegalArgumentException("需要uint32");
        if(!d.path("valid").isBoolean() || d.get("age_ms").asLong() < -1 || d.get("age_ms").asLong()>Integer.MAX_VALUE)throw new IllegalArgumentException("无效valid/age");
        if(d.get("valid").asBoolean() && d.get("age_ms").asLong()<0)throw new IllegalArgumentException("有效帧age必须非负");
        for(String k:signalKeys(d))if(!d.path(k).isNumber() || !Double.isFinite(d.get(k).asDouble()) || Math.abs(d.get(k).asDouble())>Float.MAX_VALUE)throw new IllegalArgumentException("无效通道数值 "+k);
    }
    public static List<Row> load(ObjectMapper mapper,String format) throws IOException {
        if(!List.of("JSONL","PCAP").contains(format))throw new IllegalArgumentException("内置抓包只能选择JSONL/PCAP");
        try(InputStream input=WheelCapture.class.getResourceAsStream("/wheel-capture/capture."+format.toLowerCase(Locale.ROOT))) {
            if(input==null)throw new IOException("缺少随包抓包资源");
            return parse(mapper,format,input.readAllBytes()).rows();
        }
    }
    public static Parsed parse(ObjectMapper mapper,String format,byte[] bytes) throws IOException {
        if(bytes.length==0)throw new IllegalArgumentException("抓包文件为空");
        if(bytes.length>MAX_BYTES)throw new IllegalArgumentException("抓包文件最大64 MiB");
        Decoder d=new Decoder(mapper);
        switch(format) {
            case "JSONL" -> d.jsonl(bytes);
            case "PCAP" -> d.pcap(bytes);
            case "PCAPNG" -> d.pcapng(bytes);
            default -> throw new IllegalArgumentException("请选择JSONL、NDJSON、PCAP或PCAPNG文件");
        }
        if(d.rows.isEmpty())throw new IllegalArgumentException("文件中没有可用的21字段status遥测帧");
        return new Parsed(List.copyOf(d.rows),d.skipped,d.hasTime);
    }
    private static final class Decoder {
        final ObjectReader reader;
        final List<Row> rows=new ArrayList<>();
        int skipped;boolean hasTime=true;
        Decoder(ObjectMapper mapper){reader=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);}
        JsonNode json(byte[] b)throws IOException{return reader.readTree(b);}
        void add(JsonNode status,Long time,String rawStatusJson) {
            validate(status);
            if(!rows.isEmpty() && !statusSchema(rows.get(0).status()).equals(statusSchema(status)))throw new IllegalArgumentException("一个抓包中不能混用不同status字段布局，请分开采集");
            if(rows.size()>=MAX_FRAMES)throw new IllegalArgumentException("抓包最多100000帧");
            if(time==null)hasTime=false;
            long ms=time==null?Math.round(rows.size()*1000.0/30):time;
            if(ms<0 || ms>253402300799999L)throw new IllegalArgumentException("抓包时间戳无效");
            if(time!=null && hasTime && !rows.isEmpty() && ms<rows.get(rows.size()-1).captureMs())throw new IllegalArgumentException("抓包时间戳倒退，请检查文件或重新导出");
            rows.add(new Row(ms,status,rawStatusJson));
        }
        Long time(JsonNode node,String key){
            JsonNode t=node.get(key);if(t==null || t.isNull())return null;
            if(!t.isIntegralNumber() || !t.canConvertToLong())throw new IllegalArgumentException(key+"必须为整数毫秒时间戳");
            return t.asLong();
        }
        void jsonl(byte[] bytes)throws IOException {
            String text;
            try{text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}
            catch(CharacterCodingException e){throw new IllegalArgumentException("JSONL需要UTF-8编码");}
            if(text.startsWith("\ufeff"))text=text.substring(1);
            try(BufferedReader lines=new BufferedReader(new StringReader(text))){
                String line;int n=0;
                while((line=lines.readLine())!=null){n++;if(line.isBlank())continue;
                    try{
                        JsonNode r=reader.readTree(line),status;Long stamp;String rawStatusJson;
                        if(r==null || !r.isObject())throw new IllegalArgumentException("每行必须是JSON对象");
                        if(r.has("payload")){
                            if(!r.get("payload").isTextual())throw new IllegalArgumentException("payload必须为原始JSON字符串");
                            byte[] raw=r.get("payload").asText().getBytes(StandardCharsets.UTF_8);
                            if(r.has("hex") && (!r.get("hex").isTextual() || !Arrays.equals(raw,HexFormat.of().parseHex(r.get("hex").asText()))))throw new IllegalArgumentException("录包hex/payload不一致");
                            if(r.has("len") && (!r.get("len").isIntegralNumber() || r.get("len").asLong()!=raw.length))throw new IllegalArgumentException("录包len/payload不一致");
                            status=json(raw);rawStatusJson=r.get("payload").asText();stamp=time(r,"t_ms");
                        }else if(r.has("status")){
                            status=r.get("status");rawStatusJson=r.path("rawStatusJson").asText(status.toString());if(!json(rawStatusJson.getBytes(StandardCharsets.UTF_8)).equals(status))throw new IllegalArgumentException("rawStatusJson与status不一致");stamp=time(r,"captureUnixMs");
                            if(stamp==null)stamp=time(r,"receivedUnixMs");
                        }else{status=r;rawStatusJson=line;stamp=null;}
                        if(!"status".equals(status.path("type").asText())){skipped++;continue;}
                        add(status,stamp,rawStatusJson);
                    }catch(Exception e){throw new IllegalArgumentException("JSONL第"+n+"行："+message(e),e);}
                }
            }
        }
        void pcap(byte[] bytes)throws IOException {
            ByteBuffer b=ByteBuffer.wrap(bytes);if(b.remaining()<24)throw new IllegalArgumentException("截断PCAP文件头");
            int magic=b.getInt();boolean nanos;
            if(magic==0xa1b2c3d4 || magic==0xa1b23c4d){b.order(ByteOrder.BIG_ENDIAN);nanos=magic==0xa1b23c4d;}
            else if(magic==0xd4c3b2a1 || magic==0x4d3cb2a1){b.order(ByteOrder.LITTLE_ENDIAN);nanos=magic==0x4d3cb2a1;}
            else throw new IllegalArgumentException("无效经典PCAP文件头；PCAPNG请使用.pcapng扩展名");
            if(b.getShort()!=2 || b.getShort()!=4)throw new IllegalArgumentException("不支持的PCAP版本");
            b.position(20);int link=b.getInt();checkLink(link);int packet=0;
            while(b.hasRemaining()){
                packet++;if(b.remaining()<16)throw new IllegalArgumentException("截断PCAP记录头 #"+packet);
                long sec=Integer.toUnsignedLong(b.getInt()),fraction=Integer.toUnsignedLong(b.getInt());int size=b.getInt(),original=b.getInt();
                if(fraction>=(nanos?1000000000L:1000000L) || size<0 || size!=original || size>b.remaining())throw new IllegalArgumentException("截断或无效PCAP包 #"+packet);
                byte[] frame=new byte[size];b.get(frame);udp(frame,link,sec*1000+fraction/(nanos?1000000:1000),packet);
            }
        }
        void pcapng(byte[] bytes)throws IOException {
            ByteBuffer b=ByteBuffer.wrap(bytes);List<NetworkInterface> interfaces=new ArrayList<>();boolean section=false;int packet=0;
            while(b.hasRemaining()){
                int start=b.position();if(b.remaining()<12)throw new IllegalArgumentException("截断PCAPNG块");
                boolean header=b.getInt(start)==0x0a0d0d0a;
                if(header){
                    if(b.remaining()<28)throw new IllegalArgumentException("截断PCAPNG节头");
                    int bom=ByteBuffer.wrap(bytes,start+8,4).getInt();
                    if(bom==0x1a2b3c4d)b.order(ByteOrder.BIG_ENDIAN);else if(bom==0x4d3c2b1a)b.order(ByteOrder.LITTLE_ENDIAN);else throw new IllegalArgumentException("PCAPNG字节序无效");
                    section=true;interfaces.clear();
                }else if(!section)throw new IllegalArgumentException("PCAPNG缺少节头");
                int type=b.getInt(start),length=b.getInt(start+4);
                if(length<12 || length%4!=0 || length>b.remaining() || b.getInt(start+length-4)!=length)throw new IllegalArgumentException("PCAPNG块长度无效");
                int end=start+length-4;
                if(header){if(length<28 || b.getShort(start+12)!=1)throw new IllegalArgumentException("不支持的PCAPNG版本");}
                else if(type==1){
                    if(length<20)throw new IllegalArgumentException("截断PCAPNG接口");
                    int link=Short.toUnsignedInt(b.getShort(start+8));BigInteger resolution=BigInteger.TEN.pow(6);long offset=0;
                    for(int pos=start+16;pos+4<=end;){
                        int code=Short.toUnsignedInt(b.getShort(pos)),size=Short.toUnsignedInt(b.getShort(pos+2));pos+=4;
                        if(pos+size>end)throw new IllegalArgumentException("PCAPNG接口选项截断");if(code==0)break;
                        if(code==9){if(size!=1)throw new IllegalArgumentException("PCAPNG时间分辨率无效");int v=bytes[pos]&255;resolution=BigInteger.valueOf((v&128)!=0?2:10).pow(v&127);}
                        if(code==14){if(size!=8)throw new IllegalArgumentException("PCAPNG时间偏移无效");offset=b.getLong(pos);}
                        pos+=(size+3)&~3;
                    }
                    interfaces.add(new NetworkInterface(link,resolution,offset));
                }else if(type==6 || type==2){
                    packet++;if(length<32)throw new IllegalArgumentException("截断PCAPNG数据包");
                    int index=type==6?b.getInt(start+8):Short.toUnsignedInt(b.getShort(start+8));
                    if(index<0 || index>=interfaces.size())throw new IllegalArgumentException("PCAPNG接口编号无效");
                    var network=interfaces.get(index);int size=b.getInt(start+20),original=b.getInt(start+24);
                    if(size<0 || size!=original || size>end-start-28)throw new IllegalArgumentException("截断PCAPNG数据包 #"+packet);
                    long ticks=(Integer.toUnsignedLong(b.getInt(start+12))<<32)|Integer.toUnsignedLong(b.getInt(start+16));
                    BigInteger ms=new BigInteger(Long.toUnsignedString(ticks)).multiply(BigInteger.valueOf(1000)).divide(network.ticksPerSecond()).add(BigInteger.valueOf(network.offsetSeconds()).multiply(BigInteger.valueOf(1000)));
                    if(ms.signum()<0 || ms.compareTo(BigInteger.valueOf(253402300799999L))>0)throw new IllegalArgumentException("PCAPNG时间戳无效");
                    udp(Arrays.copyOfRange(bytes,start+28,start+28+size),network.link(),ms.longValueExact(),packet);
                }else if(type==3){
                    packet++;if(length<16 || interfaces.isEmpty())throw new IllegalArgumentException("截断PCAPNG简单包");
                    int size=b.getInt(start+8);if(size<0 || size>end-start-12)throw new IllegalArgumentException("截断PCAPNG简单包");
                    udp(Arrays.copyOfRange(bytes,start+12,start+12+size),interfaces.get(0).link(),null,packet);
                }
                b.position(start+length);
            }
        }
        void udp(byte[] f,int link,Long time,int packet)throws IOException {
            int ip;ByteBuffer p=ByteBuffer.wrap(f).order(ByteOrder.BIG_ENDIAN);
            switch(link){
                case 1 -> {
                    if(f.length<14){skipped++;return;}
                    int protocol=Short.toUnsignedInt(p.getShort(12));ip=14;
                    while(protocol==0x8100 || protocol==0x88a8 || protocol==0x9100){if(ip+4>f.length){skipped++;return;}protocol=Short.toUnsignedInt(p.getShort(ip+2));ip+=4;}
                    if(protocol!=0x0800){skipped++;return;}
                }
                case 101,228 -> ip=0;
                case 0,108 -> ip=4;
                case 113 -> {if(f.length<16 || p.getShort(14)!=(short)0x0800){skipped++;return;}ip=16;}
                case 276 -> {if(f.length<20 || p.getShort(0)!=(short)0x0800){skipped++;return;}ip=20;}
                default -> {skipped++;return;}
            }
            if(f.length<ip+20 || (f[ip]>>>4&15)!=4 || f[ip+9]!=17){skipped++;return;}
            int ihl=(f[ip]&15)*4,total=Short.toUnsignedInt(p.getShort(ip+2));
            if((p.getShort(ip+6)&0x3fff)!=0){skipped++;return;}
            if(ihl<20 || total<ihl+8 || ip+total>f.length)throw new IllegalArgumentException("无效IPv4 UDP包 #"+packet);
            int offset=ip+ihl,len=Short.toUnsignedInt(p.getShort(offset+4));
            if(len<8 || len!=total-ihl)throw new IllegalArgumentException("UDP长度不符 #"+packet);
            byte[] payload=Arrays.copyOfRange(f,offset+8,offset+len);String text=new String(payload,StandardCharsets.UTF_8).strip();
            if(!text.startsWith("{")){skipped++;return;}
            JsonNode status;
            try{status=json(payload);}catch(IOException e){if(text.contains("\"status\""))throw new IllegalArgumentException("遥测JSON损坏，包 #"+packet,e);skipped++;return;}
            if(status==null || !"status".equals(status.path("type").asText())){skipped++;return;}
            try{add(status,time,new String(payload,StandardCharsets.UTF_8));}catch(IllegalArgumentException e){throw new IllegalArgumentException("遥测包 #"+packet+"："+message(e),e);}
        }
    }
    private static void checkLink(int link){if(!List.of(1,101,228,0,108,113,276).contains(link))throw new IllegalArgumentException("不支持的PCAP链路类型 "+link+"；请导出Ethernet、Raw IPv4或Linux cooked抓包");}
    private static String message(Exception e){return e.getMessage()==null?"格式无效":e.getMessage();}
}
