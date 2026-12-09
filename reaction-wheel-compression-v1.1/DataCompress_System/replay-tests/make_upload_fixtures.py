"""Deterministic synthetic inputs for capture import tests; never device measurements."""
import argparse, json, struct
from pathlib import Path


def generate(out):
    out.mkdir(parents=True, exist_ok=True)
    start = 1796788800000
    fields = ['gx','gy','gz','ax','ay','m1','m2','m3','iq1','iq2','iq3','pid1','pid2','pid3','rcx','rcy']
    statuses = []
    for i in range(90):
        d = dict(type='status', seq=1000000+i, up_ms=900000+i*33, age_ms=3, valid=True)
        d.update({key: round((j+1)*10+i/100, 2) for j,key in enumerate(fields)})
        statuses.append(d)
    payloads = [json.dumps(d,separators=(',',':')).encode() for d in statuses]
    records = [dict(t_ms=start+i*33, payload=p.decode(), hex=p.hex(), len=len(p)) for i,p in enumerate(payloads)]
    (out/'console-capture.jsonl').write_text('\n'.join(json.dumps(r) for r in records)+'\n')
    (out/'native-status.ndjson').write_text('\n'.join(p.decode() for p in payloads)+'\n')
    (out/'offline-wrapped.jsonl').write_text('\n'.join(json.dumps(dict(status=d,captureUnixMs=start+i*33,ordinal=i)) for i,d in enumerate(statuses))+'\n')
    (out/'expected.json').write_text(json.dumps(statuses,indent=2)+'\n')

    def ethernet(payload):
        udp = struct.pack('!HHHH',8889,8008,len(payload)+8,0)+payload
        ip = struct.pack('!BBHHHBBH4s4s',0x45,0,len(udp)+20,0,0,64,17,0,b'\xc0\xa8\x00\x09',b'\xc0\xa8\x00\x01')
        return b'\0'*12+b'\x08\0'+ip+udp
    frames = [(start,b'\0'*12+b'\x08\x06'+b'\0'*28), (start,ethernet(b'{"type":"pong"}'))]
    frames += [(start+i*33,ethernet(p)) for i,p in enumerate(payloads)]
    data=struct.pack('<IHHIIII',0xa1b2c3d4,2,4,0,0,65535,1)
    for ms,f in frames:data+=struct.pack('<IIII',ms//1000,ms%1000*1000,len(f),len(f))+f
    (out/'mixed-traffic.pcap').write_bytes(data)

    def block(kind,body):
        assert len(body)%4==0
        return struct.pack('<II',kind,len(body)+12)+body+struct.pack('<I',len(body)+12)
    data=block(0x0a0d0d0a,struct.pack('<IHHq',0x1a2b3c4d,1,0,-1))
    options=struct.pack('<HHB3xHH',9,1,9,0,0)
    data+=block(1,struct.pack('<HHI',1,0,65535)+options)
    for ms,f in frames:
        stamp=ms*1000000
        body=struct.pack('<IIIII',0,stamp>>32,stamp&0xffffffff,len(f),len(f))+f
        body+=b'\0'*((-len(body))%4)
        data+=block(6,body)
    (out/'wireshark-traffic.pcapng').write_bytes(data)
    return {'frames':90,'skippedPacketsInNetworkCaptures':2,'firstSeq':1000000}

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--output',type=Path,default=Path(__file__).resolve().parents[1]/'backend/src/test/resources/capture-upload')
    a=p.parse_args();print(generate(a.output))
