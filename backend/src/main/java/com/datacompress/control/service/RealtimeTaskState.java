package com.datacompress.control.service;
import com.datacompress.control.domain.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
final class RealtimeTaskState {
    final TransferTaskEntity parent;
    final MessageDigest originalDigest,restoredDigest;
    volatile boolean sourceClosed,failed;
    volatile String target="",sourceMode="";
    volatile long submitted,verified,samples,wireBytes,processedBytes,profileBytes;
    volatile double queueMillis;
    volatile long strategyStarted;
    volatile List<AlgorithmProfile> profiles=List.of();
    RealtimeTaskState(TransferTaskEntity p){parent=p;try{originalDigest=MessageDigest.getInstance("SHA-256");restoredDigest=MessageDigest.getInstance("SHA-256");}catch(Exception e){throw new IllegalStateException(e);}}
    synchronized Map<String,Object> snapshot(){
        Map<String,Object>s=new LinkedHashMap<>();s.put("taskId",parent.id);s.put("submittedWindows",submitted);s.put("verifiedWindows",verified);s.put("samples",samples);s.put("wireBytes",wireBytes);s.put("processedBytes",processedBytes);s.put("queueMillis",queueMillis);s.put("profiles",profiles);s.put("profileBytes",profileBytes);s.put("sourceClosed",sourceClosed);s.put("failed",failed);s.put("mode",parent.mode);s.put("target",target);s.put("sourceMode",sourceMode);s.put("timingBasis","UDP_RECEIPT_MEASURED");return s;
    }
}
