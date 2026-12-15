package com.datacompress.control.service;

/** Display/export projection only. Never modifies the original command code. */
public final class WheelAttitudeCommand {
    private WheelAttitudeCommand() {}
    public static Double degrees(double code,int axis){
        if(axis<1 || axis>3)throw new IllegalArgumentException("姿态轴需为1/2/3");
        if(!Double.isFinite(code) || code < -127 || code > 128)return null;
        double extent=axis==2?180:6.5;
        return code==0?0:code/(code<0?127:128)*extent;
    }
}
