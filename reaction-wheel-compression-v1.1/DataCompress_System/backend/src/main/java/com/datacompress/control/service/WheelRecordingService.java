package com.datacompress.control.service;
import com.fasterxml.jackson.databind.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.PreDestroy;
import org.slf4j.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.*;
@Service
public class WheelRecordingService {
    private static final Logger log=LoggerFactory.getLogger(WheelRecordingService.class);
    private final Path root;private final ObjectMapper mapper;private final Map<String,WriterSet> writers=new ConcurrentHashMap<>();
    private static final String CSV_PREFIX="receivedUnixMs,captureUnixMs,origin,ordinal,loopIndex,type,seq,up_ms,age_ms,valid,";
    public WheelRecordingService(ObjectMapper m,@Value("${wheel.recording.dir:runtime/wheel-recordings}")String path){mapper=m;root=Path.of(path).toAbsolutePath().normalize();}
    private String key(String role,String run){if(!List.of("sender","receiver").contains(role)||run==null||!run.matches("[a-fA-F0-9-]{36}"))throw new IllegalArgumentException("无效记录会话");return role+"/"+run;}
    private WriterSet writer(String role,String run){String key=key(role,run);WriterSet w=writers.computeIfAbsent(key,k->{try{return new WriterSet(root.resolve(k));}catch(IOException e){throw new UncheckedIOException(e);}});w.usedAt=System.currentTimeMillis();if(writers.size()>8)for(var e:writers.entrySet())if(!e.getKey().equals(key)&&System.currentTimeMillis()-e.getValue().usedAt>30000&&writers.remove(e.getKey(),e.getValue()))synchronized(e.getValue()){try{e.getValue().close();}catch(IOException ignored){}}return w;}
    public void begin(String role,String run){event(role,run,"START","记录会话启动");name(role,run);}
    public void source(String run,JsonNode frame){try{WriterSet w=writer("sender",run);synchronized(w){w.source.write(mapper.writeValueAsString(frame)+"\n");writeCsv(w,frame);w.source.flush();w.csv.flush();w.sourceCount++;}}catch(IOException e){throw new UncheckedIOException(e);}}
    public void packet(String role,String run,byte[] wire,List<JsonNode> frames){try{WriterSet w=writer(role,run);synchronized(w){w.packets.write(new String(wire,StandardCharsets.UTF_8)+"\n");w.packets.flush();if(role.equals("receiver"))for(JsonNode f:frames){w.received.write(mapper.writeValueAsString(f)+"\n");writeCsv(w,f);w.receivedCount++;}w.received.flush();w.csv.flush();w.packetCount++;}
        JsonNode p=mapper.readTree(wire);String latest=frames.isEmpty()?"无源样本":frames.get(frames.size()-1).path("status").toString();event(role,run,"PACKET","包"+p.path("packetSeq").asLong()+" "+p.path("algorithm").asText()+"/"+p.path("level").asInt()+" 样本"+frames.size()+" 已写入离线文件；最新="+latest);
    }catch(IOException e){throw new UncheckedIOException(e);}}
    private void writeCsv(WriterSet w,JsonNode f)throws IOException{
        JsonNode d=f.path("status");List<String> fields=WheelCapture.signalKeys(d);
        if(w.fields==null){w.fields=fields;w.includeType=true;w.csv.write(CSV_PREFIX+String.join(",",fields)+(fields.equals(WheelCapture.FINAL_KEYS)?",cmd1_deg,cmd2_deg,cmd3_deg,cmd_code_valid":"")+"\n");}
        if(!w.fields.equals(fields))throw new IllegalArgumentException("同一离线会话的status字段布局变化，请新建会话");
        w.csv.write(f.path("receivedUnixMs").asText()+","+f.path("captureUnixMs").asText("")+","+f.path("origin").asText()+","+f.path("ordinal").asLong()+","+f.path("loopIndex").asLong()+","+(w.includeType?d.path("type").asText()+",":"")+d.path("seq").asLong()+","+d.path("up_ms").asLong()+","+d.path("age_ms").asLong()+","+d.path("valid").asBoolean());
        for(String key:fields)w.csv.write(","+d.get(key).asText());
        if(fields.equals(WheelCapture.FINAL_KEYS)){
            boolean mapped=true;for(int axis=1;axis<=3;axis++){Double degrees=WheelAttitudeCommand.degrees(d.get("cmd"+axis).asDouble(),axis);w.csv.write(","+(degrees==null?"":Double.toString(degrees)));mapped&=degrees!=null;}
            w.csv.write(","+mapped);
        }
        w.csv.write("\n");
    }
    public void event(String role,String run,String type,String message){WriterSet w=writer(role,run);Map<String,Object> e=Map.of("time",Instant.now().toString(),"type",type,"message",message);synchronized(w){try{w.events.write(mapper.writeValueAsString(e)+"\n");w.events.flush();w.recent.add(e);if(w.recent.size()>60)w.recent.removeFirst();}catch(IOException x){throw new UncheckedIOException(x);}}log.info("[Wheel {} {}] {}",role,run,message);}
    public String name(String role,String run) {
        Path dir=root.resolve(key(role,run)),file=dir.resolve("recording-name.txt");
        if(!Files.isDirectory(dir))throw new IllegalArgumentException("记录不存在");
        try {
            if(Files.exists(file))return Files.readString(file,StandardCharsets.UTF_8).strip();
            Instant created=Files.readAttributes(dir,java.nio.file.attribute.BasicFileAttributes.class).creationTime().toInstant();
            String label=(role.equals("sender")?"TX_":"RX_")+DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneId.of("Asia/Shanghai")).format(created)+"_"+run.replace("-", "").substring(0,6);
            try{Files.writeString(file,label+"\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}catch(FileAlreadyExistsException concurrent){return Files.readString(file,StandardCharsets.UTF_8).strip();}
            return label;
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    public Map<String,Object> status(String role,String run) {
        if(run==null||run.isBlank())return Map.of();WriterSet w=writers.get(key(role,run));
        if(w==null){if(!Files.isDirectory(root.resolve(key(role,run))))return Map.of();return Map.of("runId",run,"name",name(role,run),"download","/api/wheel/replay/recordings/"+role+"/"+run+".zip");}
        synchronized(w){return Map.of("runId",run,"name",name(role,run),"sourceFrames",w.sourceCount,"receivedFrames",w.receivedCount,"packets",w.packetCount,"events",List.copyOf(w.recent),"download","/api/wheel/replay/recordings/"+role+"/"+run+".zip");}
    }
    public List<Map<String,Object>> list(String role)throws IOException{
        if(!List.of("sender","receiver").contains(role))throw new IllegalArgumentException("记录角色无效");Path dir=root.resolve(role);if(!Files.isDirectory(dir))return List.of();
        try(var files=Files.list(dir)){List<Map<String,Object>> out=new ArrayList<>();for(Path p:files.filter(Files::isDirectory).sorted(Comparator.comparing(Path::getFileName).reversed()).toList()){String run=p.getFileName().toString();if(!run.matches("[a-fA-F0-9-]{36}"))continue;Path csv=p.resolve("telemetry.csv"),compressed=p.resolve("compressed-udp.jsonl");out.add(Map.of("runId",run,"name",name(role,run),"csvBytes",Files.exists(csv)?Files.size(csv):0,"compressedBytes",Files.exists(compressed)?Files.size(compressed):0,"updated",Files.exists(csv)?Files.getLastModifiedTime(csv).toMillis():0,"download","/api/wheel/replay/recordings/"+role+"/"+run+".zip"));}out.sort(Comparator.comparingLong(m->-((Number)m.get("updated")).longValue()));return List.copyOf(out);}
    }
    public void zip(String role,String run,OutputStream output)throws IOException{
        Path dir=root.resolve(key(role,run));if(!Files.isDirectory(dir))throw new IllegalArgumentException("记录不存在");
        Map<Path,Long> sizes=new LinkedHashMap<>();WriterSet w=writers.get(key(role,run));Object lock=w==null?this:w;
        synchronized(lock){if(w!=null)w.flush();try(var files=Files.list(dir)){for(Path f:files.filter(Files::isRegularFile).sorted().toList())sizes.put(f,Files.size(f));}}
        try(ZipOutputStream zip=new ZipOutputStream(output)){for(var e:sizes.entrySet()){zip.putNextEntry(new ZipEntry(e.getKey().getFileName().toString()));try(InputStream in=Files.newInputStream(e.getKey())){long left=e.getValue();byte[] b=new byte[8192];while(left>0){int n=in.read(b,0,(int)Math.min(left,b.length));if(n<0)break;zip.write(b,0,n);left-=n;}}zip.closeEntry();}}
    }
    private static final class WriterSet {
        final BufferedWriter source,received,csv,packets,events;final Deque<Map<String,Object>> recent=new ArrayDeque<>();long sourceCount,receivedCount,packetCount;volatile long usedAt;boolean closed,includeType;List<String> fields;
        WriterSet(Path p)throws IOException{Files.createDirectories(p);source=open(p.resolve("source-frames.jsonl"));received=open(p.resolve("received-frames.jsonl"));packets=open(p.resolve("compressed-udp.jsonl"));events=open(p.resolve("recording-log.jsonl"));Path c=p.resolve("telemetry.csv");boolean header=!Files.exists(c)||Files.size(c)==0;csv=open(c);if(!header){try(var reader=Files.newBufferedReader(c,StandardCharsets.UTF_8)){String[] keys=reader.readLine().split(",");includeType=Arrays.asList(keys).contains("type");int start=includeType?10:9;fields=List.of(Arrays.copyOfRange(keys,start,start+16));if(!fields.equals(WheelCapture.KEYS) && !fields.equals(WheelCapture.CURRENT_KEYS) && !fields.equals(WheelCapture.FINAL_KEYS))throw new IOException("不支持的历史CSV字段");}}}
        static BufferedWriter open(Path p)throws IOException{return Files.newBufferedWriter(p,StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        void flush()throws IOException{if(closed)return;source.flush();received.flush();csv.flush();packets.flush();events.flush();}
        void close()throws IOException{closed=true;source.close();received.close();csv.close();packets.close();events.close();}
    }
    @PreDestroy public void close(){writers.values().forEach(w->{synchronized(w){try{w.close();}catch(IOException ignored){}}});}
}
