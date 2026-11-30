#!/usr/bin/env python3
"""Synthetic 30 Hz JSON producer or read-only Debug16 UART66 -> JSON adapter."""
import argparse
import json
import math
from pathlib import Path
import socket
import struct
import time
import uuid
from protocol import SCHEMA,KEYS,canonical

def frame(device,boot,seq,values,device_ms=None,origin='synthetic'):
    return {'schema':SCHEMA,'device_id':device,'boot_id':boot,'seq':seq,'device_ms':device_ms,'origin':origin,
        'producer_unix_ms':int(time.time()*1000),'sequence_origin':'device' if device_ms is not None else 'host_parsed_frame',
        'time_origin':'device' if device_ms is not None else 'host_received','values':dict(zip(KEYS,values))}

class UART66:
    def __init__(self):self.buffer=bytearray();self.invalid=0;self.discarded=0
    def feed(self,data):
        self.buffer.extend(data);result=[]
        while self.buffer:
            pos=self.buffer.find(b'\x23')
            if pos<0:self.discarded+=len(self.buffer);self.buffer.clear();break
            self.discarded+=pos;del self.buffer[:pos]
            if len(self.buffer)<66:break
            if sum(self.buffer[1:65])&255!=self.buffer[65]:self.invalid+=1;self.discarded+=1;del self.buffer[0];continue
            result.append(struct.unpack('<16f',self.buffer[1:65]));del self.buffer[:66]
        return result

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('mode',choices=['demo','serial','replay'])
    p.add_argument('--host',default='127.0.0.1');p.add_argument('--port',type=int,default=9010);p.add_argument('--device-id',default='wheel-01');p.add_argument('--hz',type=float,default=30);p.add_argument('--seconds',type=float,default=10)
    p.add_argument('--serial-port');p.add_argument('--baud',type=int,default=230400);p.add_argument('--file',type=Path);a=p.parse_args()
    if not math.isfinite(a.hz) or not 0<a.hz<=200:p.error('hz must be 0..200')
    if not math.isfinite(a.seconds) or a.seconds<=0:p.error('seconds must be positive')
    sock=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);boot=uuid.uuid4().hex;seq=0;source=None;parser=UART66()
    try:
        if a.mode=='demo':
            start=time.monotonic();deadline=start
            while time.monotonic()-start<a.seconds:
                x=seq/a.hz
                values=[20*math.sin(x+i*.3) for i in range(3)]+[2*math.sin(x),3*math.cos(x)]+[60+10*math.sin(x+i) for i in range(3)]+[.3*math.sin(x+i) for i in range(3)]+[.1*math.cos(x+i) for i in range(3)]+[0,0]
                sock.sendto(canonical(frame(a.device_id,boot,seq,values,int(x*1000))), (a.host,a.port));seq+=1;deadline+=1/a.hz;time.sleep(max(0,deadline-time.monotonic()))
        else:
            if a.mode=='serial':
                if not a.serial_port:p.error('--serial-port required')
                try:import serial
                except ImportError:p.error('install pyserial==3.5 for serial mode')
                source=serial.Serial(a.serial_port,a.baud,timeout=.1)
                print('Read-only serial. No telemetry enable or motor commands are sent.',flush=True)
            else:
                if not a.file:p.error('--file required')
                source=a.file.open('rb')
            deadline=time.monotonic()
            while True:
                data=source.read(min(max(source.in_waiting,1),4096) if a.mode=='serial' else 4096)
                if a.mode=='replay' and not data:break
                for values in parser.feed(data):
                    if not all(math.isfinite(v) for v in values):print('Rejected non-finite UART frame',flush=True);continue
                    sock.sendto(canonical(frame(a.device_id,boot,seq,values,origin='hardware' if a.mode=='serial' else 'replay')),(a.host,a.port));seq+=1
                    if a.mode=='replay':deadline+=1/a.hz;time.sleep(max(0,deadline-time.monotonic()))
    except KeyboardInterrupt:pass
    finally:
        if source:source.close()
        sock.close();print(json.dumps({'sentJSONFrames':seq,'UARTInvalidCandidates':parser.invalid,'UARTDiscardedBytes':parser.discarded,'origin':'synthetic' if a.mode=='demo' else a.mode}))
if __name__=='__main__':main()
