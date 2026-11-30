"""Read the supplied JSONL/PCAP and adapt native ESP32 status without motor I/O."""
import hashlib
import json
from pathlib import Path
import struct
import time
import uuid
from protocol import CUBLI_SCHEMA,CUBLI_KEYS,KEYS,validate_status,validate_frame

class StatusAdapter:
    def __init__(self,device='wheel-01',origin='hardware'):
        self.device=device;self.origin=origin;self.boot='inferred-'+uuid.uuid4().hex;self.high=None;self.reboots=0
    def convert(self,doc):
        validate_status(doc)
        # No boot ID exists on wire. Only infer a restart from BOTH clocks resetting
        # substantially. Small backward steps are reordering; uint32 wrap is not reboot.
        if self.high is not None:
            old_seq,old_up=self.high
            wrapped=old_up>0xffff0000 and doc['up_ms']<65536
            if not wrapped and old_up-doc['up_ms']>5000 and old_seq-doc['seq']>100 and doc['seq']<100:
                self.boot='inferred-'+uuid.uuid4().hex;self.high=None;self.reboots+=1
        if self.high is None or 0<((doc['seq']-self.high[0])&0xffffffff)<2**31:self.high=(doc['seq'],doc['up_ms'])
        return validate_frame({'schema':CUBLI_SCHEMA,'device_id':self.device,'boot_id':self.boot,
            'seq':doc['seq'],'device_ms':None,'gateway_ms':doc['up_ms'],'received_unix_ms':int(time.time()*1000),
            'origin':self.origin,'sequence_origin':'gateway_reported','time_origin':'gateway_received',
            'values':dict(zip(KEYS,[doc[k] for k in CUBLI_KEYS])),'source_status':doc})

def read_capture(path):
    path=Path(path)
    if path.suffix.lower()=='.pcap':return read_pcap(path)
    records=[]
    with path.open(encoding='utf-8-sig') as source:
        for number,line in enumerate(source,1):
            if not line.strip():continue
            row=json.loads(line);payload=bytes.fromhex(row['hex']) if 'hex' in row else row['payload'].encode('utf-8')
            if row.get('len',len(payload))!=len(payload) or ('payload' in row and row['payload'].encode()!=payload):raise ValueError('JSONL payload/hex/length mismatch at line '+str(number))
            validate_status(json.loads(payload));records.append((row['t_ms']/1000,payload))
    if not records:raise ValueError('empty capture')
    return records

def read_pcap(path):
    data=Path(path).read_bytes();magic=data[:4]
    variants={b'\xd4\xc3\xb2\xa1':('<',1e6),b'\xa1\xb2\xc3\xd4':('>',1e6),b'\x4d\x3c\xb2\xa1':('<',1e9),b'\xa1\xb2\x3c\x4d':('>',1e9)}
    if len(data)<24 or magic not in variants:raise ValueError('classic PCAP required')
    endian,scale=variants[magic];header=struct.unpack(endian+'IHHIIII',data[:24])
    if header[-1]!=1:raise ValueError('Ethernet PCAP required')
    pos=24;records=[]
    while pos<len(data):
        if pos+16>len(data):raise ValueError('truncated PCAP record')
        sec,sub,cap,original=struct.unpack(endian+'IIII',data[pos:pos+16]);pos+=16
        if cap!=original or pos+cap>len(data):raise ValueError('truncated PCAP packet')
        frame=data[pos:pos+cap];pos+=cap
        if len(frame)<42 or frame[12:14]!=b'\x08\x00':continue
        ip=frame[14:];ihl=(ip[0]&15)*4;total=int.from_bytes(ip[2:4],'big')
        if ip[9]!=17:continue
        if ihl<20 or len(ip)<total or int.from_bytes(ip[6:8],'big')&0x3fff:raise ValueError('fragmented/invalid IPv4 not supported in capture reader')
        udp=ip[ihl:total];length=int.from_bytes(udp[4:6],'big')
        if length<8 or len(udp)!=length:raise ValueError('invalid UDP length')
        payload=udp[8:];validate_status(json.loads(payload));records.append((sec+sub/scale,payload))
    if not records:raise ValueError('no Cubli UDP records')
    return records

def capture_summary(path):
    rows=read_capture(path);docs=[json.loads(w) for _,w in rows];seq=[d['seq'] for d in docs]
    duration=rows[-1][0]-rows[0][0];unique=set(seq)
    return {'file':Path(path).name,'sha256':hashlib.sha256(Path(path).read_bytes()).hexdigest(),
        'packets':len(rows),'durationSeconds':round(duration,6),'averageIntervalHz':(len(rows)-1)/duration,
        'uniqueSequences':len(unique),'missingSequencesInRange':max(seq)-min(seq)+1-len(unique),
        'backwardSequenceTransitions':sum(b<a for a,b in zip(seq,seq[1:])),
        'nonUnitSequenceTransitions':sum(b-a!=1 for a,b in zip(seq,seq[1:])),
        'payloadBytes':[min(len(w) for _,w in rows),max(len(w) for _,w in rows)],
        'invalidSourceSamples':sum(not d['valid'] for d in docs),'ageMsRange':[min(d['age_ms'] for d in docs),max(d['age_ms'] for d in docs)],
        'seqRange':[min(seq),max(seq)],'nonzeroCounts':{k:sum(d[k]!=0 for d in docs) for k in CUBLI_KEYS}}
