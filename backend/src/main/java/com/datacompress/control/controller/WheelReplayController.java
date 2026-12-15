package com.datacompress.control.controller;
import com.datacompress.control.service.WheelReplayService;
import com.datacompress.control.service.WheelCapture;
import com.datacompress.control.service.WheelCaptureStore;
import org.springframework.web.multipart.MultipartFile;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/api/wheel/replay")
public class WheelReplayController {
    private final WheelReplayService service;
    public WheelReplayController(WheelReplayService service){this.service=service;}
    @GetMapping("/options") public Map<String,Object> options()throws java.io.IOException{return service.options();}
    @PostMapping(value="/captures",consumes="multipart/form-data")
    public WheelCaptureStore.Entry upload(@RequestParam(value="file",required=false) MultipartFile file)throws java.io.IOException {
        if(file==null || file.isEmpty())throw new IllegalArgumentException("请选择非空抓包文件");
        if(file.getSize()>WheelCapture.MAX_BYTES)throw new IllegalArgumentException("抓包文件最大64 MiB");
        try{return service.uploadCapture(file.getOriginalFilename(),file.getBytes());}
        catch(java.io.IOException e){throw new IllegalArgumentException("抓包读取失败："+e.getMessage(),e);}
    }
    @GetMapping("/status") public Map<String,Object> status(){return service.status();}
    @PutMapping("/config") public WheelReplayService.Config config(@RequestBody JsonNode d){
        for(String k:new String[]{"level","udpPort","listenPort"})if(!d.path(k).isIntegralNumber() || !d.get(k).canConvertToInt())throw new IllegalArgumentException(k+"必须为整数");
        for(String k:new String[]{"loop","externalEnabled"})if(!d.path(k).isBoolean())throw new IllegalArgumentException(k+"必须为布尔值");
        for(String k:new String[]{"algorithm","capture","timing","udpHost","sourceMode","listenHost"})if(!d.path(k).isTextual())throw new IllegalArgumentException("缺少文本配置 "+k);
        return service.configure(new WheelReplayService.Config(d.get("algorithm").asText(),d.get("level").asInt(),d.get("capture").asText(),d.get("timing").asText(),d.get("loop").asBoolean(),d.get("externalEnabled").asBoolean(),d.get("udpHost").asText(),d.get("udpPort").asInt(),d.get("sourceMode").asText(),d.get("listenHost").asText(),d.get("listenPort").asInt(),d.path("strategyMode").asText("MANUAL")));
    }
    @PostMapping("/start") public Map<String,Object> start()throws Exception{return service.start();}
    @PostMapping("/stop") public Map<String,Object> stop(){return service.stop();}
}
