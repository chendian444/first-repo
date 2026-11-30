#!/usr/bin/env python3
"""JSON Debug16 -> one-second compression windows -> UDP telemetry receiver/table."""
import argparse
from collections import OrderedDict,deque
import json
import signal
import socket
import struct
import threading
import time
import uuid
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from urllib.parse import urlsplit
from protocol import CHANNELS,SCHEMA,canonical,validate_frame,encode_window,decode_window
ROOT=Path(__file__).resolve().parent

class State:
    def __init__(self,role):
        self.role=role;self.lock=threading.Lock();self.latest=None;self.latest_at=None;self.packet=None;self.window=[]
        self.counts={'accepted':0,'invalid':0,'duplicate':0,'conflictingSequence':0,'overflow':0,'sent':0,'sendErrors':0,'receivedPackets':0,'latePackets':0,'packetGaps':0,'emptyWindows':0}
        self.events=deque(maxlen=30);self.stopped=threading.Event();self.history=deque(maxlen=600);self.packet_times=deque(maxlen=30)
    def event(self,message):self.events.append({'time':time.time(),'message':message})
    def snapshot(self):
        with self.lock:
            age=None if self.latest_at is None else time.time()-self.latest_at
            return dict(role=self.role,schema=SCHEMA,channels=CHANNELS,counts=dict(self.counts),latest=self.latest,
                        latestAgeSeconds=age,online=age is not None and age<2.5,packet=self.packet,events=list(self.events),history=list(self.history),packetIntervalsMs=[(b-a)*1000 for a,b in zip(self.packet_times,list(self.packet_times)[1:])])

class WebHandler(BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def do_GET(self):
        path=urlsplit(self.path).path
        if path=='/api/status':body=canonical(self.server.state.snapshot());mime='application/json'
        elif path=='/api/window':
            with self.server.state.lock:body=canonical(self.server.state.window)
            mime='application/json'
        elif path in ('/','/app.js','/style.css'):
            name={'/':'index.html','/app.js':'app.js','/style.css':'style.css'}[path];body=(ROOT/'static'/name).read_bytes();mime={'/':'text/html','/app.js':'application/javascript','/style.css':'text/css'}[path]
        else:self.send_error(404);return
        self.send_response(200);self.send_header('Content-Type',mime+'; charset=utf-8');self.send_header('Content-Length',str(len(body)));self.send_header('Cache-Control','no-store');self.send_header('X-Content-Type-Options','nosniff');self.send_header('Content-Security-Policy',"default-src 'self'; script-src 'self'; style-src 'self'; frame-ancestors 'none'");self.end_headers()
        try:self.wfile.write(body)
        except (BrokenPipeError,ConnectionResetError):pass

class Relay:
    def __init__(self,bind,input_port,destination,state,runtime,device='wheel-01',mode='batch',period=1):
        self.state=state;self.runtime=Path(runtime);self.runtime.mkdir(parents=True,exist_ok=True)
        self.device=device;self.mode=mode;self.period=period;self.stream=uuid.uuid4().hex
        self.rx=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);self.rx.bind((bind,input_port));self.port=self.rx.getsockname()[1]
        self.tx=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);self.destination=destination
        self.seen=OrderedDict();self.buffer=[];self.packet_seq=0
        self.source_log=(self.runtime/(self.stream+'-source.jsonl')).open('x',encoding='utf-8')
        self.packet_log=(self.runtime/(self.stream+'-udp.jsonl')).open('x',encoding='utf-8')
    def accept(self,wire):
        frame=validate_frame(json.loads(wire))
        if frame['device_id']!=self.device:raise ValueError('device_id does not match configured device')
        key=(frame['boot_id'],frame['seq']);fingerprint=canonical(frame)
        with self.state.lock:
            if key in self.seen:
                if self.seen[key]!=fingerprint:self.state.counts['conflictingSequence']+=1;raise ValueError('sequence reused with different data')
                self.state.counts['duplicate']+=1;return
            if len(self.buffer)>=256:self.state.counts['overflow']+=1;raise ValueError('window full, max256')
            self.source_log.write(fingerprint.decode()+'\n');self.source_log.flush()
            self.seen[key]=fingerprint
            if len(self.seen)>2048:self.seen.popitem(last=False)
            self.buffer.append(frame);self.state.counts['accepted']+=1;self.state.latest=frame;self.state.latest_at=time.time()
            self.state.history.append({'seq':frame['seq'],'device_ms':frame['device_ms'],'values':frame['values']})
    def flush(self,start_ms,end_ms):
        with self.state.lock:frames=self.buffer;self.buffer=[]
        try:
            wire=encode_window(frames,self.device,self.stream,self.packet_seq,start_ms,end_ms,self.mode)
            self.packet_log.write(wire.decode()+'\n');self.packet_log.flush()
            self.tx.sendto(wire,self.destination)
            with self.state.lock:
                packet=json.loads(wire);packet['udp_bytes']=len(wire);packet.pop('payload');self.state.packet=packet
                self.state.window=frames;self.state.counts['sent']+=1;self.state.packet_times.append(time.monotonic())
                if not frames:self.state.counts['emptyWindows']+=1
        except (OSError,ValueError) as e:
            with self.state.lock:self.state.counts['sendErrors']+=1;self.state.event(type(e).__name__+': '+str(e)[:160])
        self.packet_seq+=1
    def run(self):
        deadline=time.monotonic()+self.period;end_ms=int(time.time()*1000+self.period*1000)
        try:
            while not self.state.stopped.is_set():
                now=time.monotonic()
                if now>=deadline:
                    self.flush(end_ms-int(self.period*1000),end_ms)
                    # Never burst-send catch-up windows after scheduler suspension.
                    skipped=max(0,int((time.monotonic()-deadline)//self.period))
                    deadline+=(skipped+1)*self.period;end_ms+=(skipped+1)*int(self.period*1000)
                self.rx.settimeout(max(.001,min(.1,deadline-time.monotonic())))
                try:wire,_=self.rx.recvfrom(32769)
                except socket.timeout:continue
                if time.monotonic()>=deadline:
                    self.flush(end_ms-int(self.period*1000),end_ms);deadline+=self.period;end_ms+=int(self.period*1000)
                try:
                    if len(wire)>32768:raise ValueError('input too large')
                    self.accept(wire)
                except (ValueError,KeyError,TypeError,OverflowError) as e:
                    with self.state.lock:self.state.counts['invalid']+=1;self.state.event(type(e).__name__+': '+str(e)[:160])
        finally:self.rx.close();self.tx.close();self.source_log.close();self.packet_log.close()

class Receiver:
    def __init__(self,bind,port,state,runtime):
        self.state=state;self.sock=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);self.sock.bind((bind,port));self.port=self.sock.getsockname()[1];self.sock.settimeout(.1)
        Path(runtime).mkdir(parents=True,exist_ok=True);self.log=(Path(runtime)/(uuid.uuid4().hex+'-received.jsonl')).open('x',encoding='utf-8')
        self.seen=OrderedDict();self.streams=OrderedDict()
    def ingest(self,wire):
        packet,frames=decode_window(wire);key=(packet['device_id'],packet['stream_id'],packet['packet_seq']);fingerprint=canonical(packet)
        with self.state.lock:
            if key in self.seen:
                if self.seen[key]!=fingerprint:raise ValueError('packet ID conflict')
                self.state.counts['duplicate']+=1;return
            self.log.write(wire.decode()+'\n');self.log.flush()
            self.seen[key]=fingerprint
            if len(self.seen)>2048:self.seen.popitem(last=False)
            stream=key[:2];last=self.streams.get(stream,-1);seq=key[2]
            late=seq<=last
            if late:self.state.counts['latePackets']+=1
            elif last>=0 and seq>last+1:self.state.counts['packetGaps']+=seq-last-1
            self.streams[stream]=max(seq,last)
            if len(self.streams)>100:self.streams.popitem(last=False)
            self.state.counts['receivedPackets']+=1;self.state.counts['accepted']+=len(frames);self.state.packet_times.append(time.monotonic())
            info=dict(packet);info.pop('payload');info['udp_bytes']=len(wire)
            if not late:
                self.state.packet=info;self.state.window=frames
                if frames:
                    self.state.latest=frames[-1];self.state.latest_at=time.time()
                    for frame in frames:self.state.history.append({'seq':frame['seq'],'device_ms':frame['device_ms'],'values':frame['values']})
                else:self.state.counts['emptyWindows']+=1
    def run(self):
        try:
            while not self.state.stopped.is_set():
                try:wire,_=self.sock.recvfrom(65535)
                except socket.timeout:continue
                try:self.ingest(wire)
                except (ValueError,KeyError,TypeError,OverflowError) as e:
                    with self.state.lock:self.state.counts['invalid']+=1;self.state.event(type(e).__name__+': '+str(e)[:160])
        finally:self.sock.close();self.log.close()

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('role',choices=['relay','receive']);p.add_argument('--bind',default='127.0.0.1');p.add_argument('--web-bind',default='127.0.0.1');p.add_argument('--web-port',type=int,default=9030)
    p.add_argument('--udp-port',type=int);p.add_argument('--dest-host',default='127.0.0.1');p.add_argument('--dest-port',type=int,default=9020);p.add_argument('--device-id',default='wheel-01');p.add_argument('--mode',choices=['batch','latest'],default='batch');p.add_argument('--runtime',type=Path)
    a=p.parse_args();state=State(a.role);runtime=a.runtime or ROOT/'runtime'/a.role
    worker=Relay(a.bind,a.udp_port or 9010,(a.dest_host,a.dest_port),state,runtime,a.device_id,a.mode) if a.role=='relay' else Receiver(a.bind,a.udp_port or 9020,state,runtime)
    web=ThreadingHTTPServer((a.web_bind,a.web_port),WebHandler);web.state=state
    thread=threading.Thread(target=worker.run,daemon=True);thread.start()
    print(f'{a.role}: UDP {a.bind}:{worker.port}; web http://{a.web_bind}:{web.server_port}; runtime {runtime.resolve()}',flush=True)
    print('Telemetry only. No motor command. UDP has no ACK/retransmission. Default 1 second logical windows.',flush=True)
    try:web.serve_forever()
    except KeyboardInterrupt:pass
    finally:state.stopped.set();thread.join(timeout=3);web.server_close()
if __name__=='__main__':main()
