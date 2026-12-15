package com.datacompress.control.controller;
import com.datacompress.control.service.WheelRecordingService;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
@RestController
@RequestMapping("/api/wheel/replay/recordings")
public class WheelRecordingController{
 private final WheelRecordingService recordings;
 public WheelRecordingController(WheelRecordingService r){recordings=r;}
 @GetMapping("/{role}")public java.util.List<java.util.Map<String,Object>> list(@PathVariable("role")String role)throws java.io.IOException{return recordings.list(role);}
 @GetMapping("/{role}/{run}.zip")public ResponseEntity<StreamingResponseBody> download(@PathVariable("role")String role,@PathVariable("run")String run){String filename=recordings.name(role,run)+".zip";return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename="+filename).contentType(MediaType.parseMediaType("application/zip")).body(out->recordings.zip(role,run,out));}
}
