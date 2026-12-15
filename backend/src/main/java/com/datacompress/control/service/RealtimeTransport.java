package com.datacompress.control.service;
/** Transport adapter called only by the original transfer worker, after strategy selection. */
public interface RealtimeTransport {
    Receipt deliver(byte[] original,byte[] compressed,String algorithm,int level) throws Exception;
    record Receipt(byte[] restored,double transferMillis,double decompressionMillis,int wireBytes,double intervalMillis){}
}
