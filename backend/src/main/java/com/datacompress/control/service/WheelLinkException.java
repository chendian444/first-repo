package com.datacompress.control.service;

import java.io.IOException;
import java.util.concurrent.*;

/** Keep actionable link diagnostics when futures and retry workers wrap exceptions. */
public final class WheelLinkException extends IOException {
    public WheelLinkException(String message,Throwable cause){super(message,cause);}
    public static String describe(Throwable error){
        Throwable e=error;
        while(e.getCause()!=null && !(e instanceof WheelLinkException) && (e instanceof CompletionException || e instanceof ExecutionException || e instanceof IllegalStateException))e=e.getCause();
        return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
    }
}
