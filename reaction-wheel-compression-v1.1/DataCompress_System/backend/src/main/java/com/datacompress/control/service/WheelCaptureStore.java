package com.datacompress.control.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Uploaded inputs live outside the JAR; names never determine storage paths. */
@Service
public class WheelCaptureStore {
    public record Entry(String id,String name,String format,long bytes,int frames,long durationMs,long fixed30DurationMs,
                        long importedAt,boolean builtin,int skippedPackets,boolean hasCaptureTime,String sha256,String statusSchema) {}
    private final ObjectMapper mapper;
    private final Path root;
    private final Map<String,Entry> entries=new LinkedHashMap<>();
    private String cachedId;
    private WheelCapture.Parsed cached;

    public WheelCaptureStore(ObjectMapper mapper,@Value("${wheel.capture.dir:../runtime/wheel-captures}")String directory)throws IOException {
        this.mapper=mapper;root=Path.of(directory).toAbsolutePath().normalize();Files.createDirectories(root);
        try(var dirs=Files.list(root)){
            for(Path dir:dirs.filter(p->p.getFileName().toString().matches("[a-f0-9-]{36}")).toList()){
                Entry e=mapper.readValue(dir.resolve("metadata.json").toFile(),Entry.class);
                if(!e.id().equals("upload:"+dir.getFileName()) || !List.of("JSONL","PCAP","PCAPNG").contains(e.format()) || !Files.isRegularFile(dir.resolve("capture.bin")))throw new IOException("上传抓包索引损坏："+dir.getFileName());
                entries.put(e.id(),e);
            }
        }
    }
    public synchronized boolean contains(String id){return "JSONL".equals(id) || "PCAP".equals(id) || entries.containsKey(id);}
    public synchronized List<Entry> list()throws IOException {
        List<Entry> result=new ArrayList<>();
        entries.values().stream().filter(e->!e.builtin()).sorted(Comparator.comparingLong(Entry::importedAt).reversed().thenComparing(Entry::id)).forEach(result::add);
        for(String id:List.of("JSONL","PCAP"))result.add(describe(id));
        return List.copyOf(result);
    }
    public synchronized Entry describe(String id)throws IOException {
        if(!contains(id))throw new IllegalArgumentException("抓包不存在，请重新选择文件");
        if(!entries.containsKey(id)){
            try(InputStream in=WheelCapture.class.getResourceAsStream("/wheel-capture/capture."+id.toLowerCase(Locale.ROOT))){
                if(in==null)throw new IOException("缺少内置抓包");byte[] bytes=in.readAllBytes();
                WheelCapture.Parsed parsed=WheelCapture.parse(mapper,id,bytes);
                entries.put(id,entry(id,"内置旧版示例 · "+id,id,bytes,parsed,true));
            }
        }
        return entries.get(id);
    }
    public synchronized WheelCapture.Parsed load(String id)throws IOException {
        if(id.equals(cachedId))return cached;
        Entry e=describe(id);byte[] bytes;
        if(e.builtin()){
            try(InputStream in=WheelCapture.class.getResourceAsStream("/wheel-capture/capture."+e.format().toLowerCase(Locale.ROOT))){if(in==null)throw new IOException("缺少内置抓包");bytes=in.readAllBytes();}
        }else{
            Path file=root.resolve(id.substring(7)).resolve("capture.bin");
            if(Files.size(file)>WheelCapture.MAX_BYTES)throw new IllegalArgumentException("抓包文件最大64 MiB");bytes=Files.readAllBytes(file);
        }
        if(!sha256(bytes).equals(e.sha256()))throw new IllegalArgumentException("抓包文件校验失败，请重新上传");
        cached=WheelCapture.parse(mapper,e.format(),bytes);cachedId=id;return cached;
    }
    public synchronized Entry upload(String filename,byte[] bytes)throws IOException {
        String name=(filename==null?"":filename).replace('\\','/');name=name.substring(name.lastIndexOf('/')+1).strip();
        if(name.isEmpty() || name.length()>180 || name.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("抓包文件名无效或过长");
        String extension=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        String format=switch(extension){case "jsonl","ndjson"->"JSONL";case "pcap"->"PCAP";case "pcapng"->"PCAPNG";default->throw new IllegalArgumentException("请选择.jsonl、.ndjson、.pcap或.pcapng抓包");};
        WheelCapture.Parsed parsed=WheelCapture.parse(mapper,format,bytes);
        String uuid=UUID.randomUUID().toString(),id="upload:"+uuid;
        Entry e=entry(id,name,format,bytes,parsed,false);Path temporary=Files.createTempDirectory(root,".import-");
        try{
            Files.write(temporary.resolve("capture.bin"),bytes);mapper.writeValue(temporary.resolve("metadata.json").toFile(),e);
            Files.move(temporary,root.resolve(uuid));
        }finally{
            if(Files.exists(temporary)){Files.deleteIfExists(temporary.resolve("capture.bin"));Files.deleteIfExists(temporary.resolve("metadata.json"));Files.deleteIfExists(temporary);}
        }
        entries.put(id,e);cachedId=id;cached=parsed;return e;
    }
    public synchronized String selected(){
        try{String id=Files.readString(root.resolve("selected.txt")).strip();return contains(id)?id:"JSONL";}catch(IOException ignored){return "JSONL";}
    }
    public synchronized void select(String id)throws IOException {
        if(!contains(id))throw new IllegalArgumentException("抓包不存在，请重新选择文件");
        Path temporary=Files.createTempFile(root,".selection-",".tmp");
        try{Files.writeString(temporary,id+"\n");Files.move(temporary,root.resolve("selected.txt"),StandardCopyOption.REPLACE_EXISTING);}finally{Files.deleteIfExists(temporary);}
    }
    private Entry entry(String id,String name,String format,byte[] bytes,WheelCapture.Parsed parsed,boolean builtin){
        var rows=parsed.rows();return new Entry(id,name,format,bytes.length,rows.size(),parsed.hasCaptureTime()?rows.get(rows.size()-1).captureMs()-rows.get(0).captureMs():0,Math.round(rows.size()*1000.0/30),builtin?0:System.currentTimeMillis(),builtin,parsed.skippedPackets(),parsed.hasCaptureTime(),sha256(bytes),WheelCapture.statusSchema(rows.get(0).status()));
    }
    private static String sha256(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}
