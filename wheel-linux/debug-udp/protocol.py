"""Versioned Debug16 JSON telemetry; 1 Hz is a batch rate, zlib is compression."""
import base64
import json
import math
import re
import zlib
SCHEMA='wheel.debug16.v1'
CUBLI_SCHEMA='cubli.status.v1'
CHANNELS=[('gyro_x','三轴角速度 X','°/s'),('gyro_y','三轴角速度 Y','°/s'),('gyro_z','三轴角速度 Z','°/s'),
 ('angle_x','融合倾角 X','°'),('angle_y','融合倾角 Y','°'),
 ('wheel1_speed','M1轮速','°/s'),('wheel2_speed','M2轮速','°/s'),('wheel3_speed','M3轮速','°/s'),
 ('wheel1_iq','M1转矩电流 Iq','A（按板端标定）'),('wheel2_iq','M2转矩电流 Iq','A（按板端标定）'),('wheel3_iq','M3转矩电流 Iq','A（按板端标定）'),
 ('controlout_m1','M1 PID输出','控制量'),('controlout_m2','M2 PID输出','控制量'),('controlout_m3','M3 PID输出','控制量'),
 ('rc_x','Rc.x_f 反馈/输入','原始单位'),('rc_y','Rc.y_f 反馈/输入','原始单位')]
KEYS=[c[0] for c in CHANNELS]
CUBLI_KEYS=['gx','gy','gz','ax','ay','m1','m2','m3','iq1','iq2','iq3','pid1','pid2','pid3','rcx','rcy']
CUBLI_CHANNELS=[(key,label,'rpm' if key in KEYS[5:8] else '无量纲' if key in KEYS[11:] else unit) for key,label,unit in CHANNELS]
MAX_RAW=2_000_000

def canonical(obj):return json.dumps(obj,ensure_ascii=False,allow_nan=False,separators=(',',':'),sort_keys=True).encode()
def identifier(value):
    if not isinstance(value,str) or not re.fullmatch('[A-Za-z0-9_-]{1,80}',value):raise ValueError('invalid identifier')
    return value

def uint(value):
    if type(value) is not int or not 0<=value<=0xffffffff:raise ValueError('uint32 required')
    return value

def validate_frame(obj):
    if not isinstance(obj,dict) or obj.get('schema') not in (SCHEMA,CUBLI_SCHEMA):raise ValueError('unsupported frame schema')
    identifier(obj['device_id']);identifier(obj['boot_id']);uint(obj['seq'])
    if obj['device_ms'] is not None:uint(obj['device_ms'])
    if obj.get('origin') not in ('hardware','replay','synthetic'):raise ValueError('origin required')
    if obj.get('sequence_origin') not in ('device','host_parsed_frame','gateway_parsed_frame','gateway_reported'):raise ValueError('sequence_origin required')
    if obj.get('time_origin') not in ('device','host_received','gateway_received'):raise ValueError('time_origin required')
    if (obj['time_origin']=='device')!=(obj['device_ms'] is not None):raise ValueError('device_ms/time_origin mismatch')
    values=obj['values']
    if not isinstance(values,dict) or set(values)!=set(KEYS):raise ValueError('exactly 16 Debug16 named values required')
    for v in values.values():
        if type(v) not in (int,float) or not math.isfinite(v) or abs(v)>3.4028234e38:raise ValueError('finite float32-range channel value required')
    allowed={'schema','device_id','boot_id','seq','device_ms','origin','sequence_origin','time_origin','values'}
    if not allowed<=set(obj) or set(obj)-allowed-{'producer_unix_ms','gateway_ms','source_status','received_unix_ms'}:raise ValueError('unknown or missing input fields')
    if 'producer_unix_ms' in obj and (type(obj['producer_unix_ms']) is not int or not 0<=obj['producer_unix_ms']<2**53):raise ValueError('invalid producer_unix_ms')
    if 'gateway_ms' in obj:uint(obj['gateway_ms'])
    if obj['schema']==CUBLI_SCHEMA:
        validate_status(obj['source_status'])
        if obj.get('gateway_ms')!=obj['source_status']['up_ms'] or obj['seq']!=obj['source_status']['seq']:raise ValueError('source status metadata mismatch')
        if obj['values']!=dict(zip(KEYS,[obj['source_status'][k] for k in CUBLI_KEYS])):raise ValueError('source value mapping mismatch')
        if type(obj.get('received_unix_ms')) is not int:raise ValueError('PC receipt time required')
    return obj

def validate_status(obj):
    if not isinstance(obj,dict) or set(obj)!=set(CUBLI_KEYS+['type','seq','up_ms','age_ms','valid']) or obj.get('type')!='status':raise ValueError('exact Cubli status fields required')
    uint(obj['seq']);uint(obj['up_ms'])
    if type(obj['valid']) is not bool or type(obj['age_ms']) is not int or not -1<=obj['age_ms']<=0x7fffffff:raise ValueError('invalid status quality')
    if obj['valid'] and obj['age_ms']<0:raise ValueError('valid status must have a nonnegative age')
    for key in CUBLI_KEYS:
        v=obj[key]
        if type(v) not in (int,float) or not math.isfinite(v) or abs(v)>3.4028234e38:raise ValueError('invalid status number')
    return obj

def encode_window(frames,device,stream,seq,start_ms,end_ms,mode='batch',schema=SCHEMA):
    if mode not in ('batch','latest'):raise ValueError('unknown mode')
    if len(frames)>256:raise ValueError('window limit 256')
    for frame in frames:
        validate_frame(frame)
        if frame['device_id']!=device:raise ValueError('mixed devices')
    if frames:schema=frames[0]['schema']
    if any(f['schema']!=schema for f in frames):raise ValueError('mixed schemas')
    if schema==CUBLI_SCHEMA and frames:
        anchors={};groups={}
        for f in frames:
            if f['boot_id'] not in anchors:anchors[f['boot_id']]=f['seq'];groups[f['boot_id']]=len(groups)
        frames=sorted(frames,key=lambda f:(groups[f['boot_id']],((f['seq']-anchors[f['boot_id']]+2**31)%2**32)-2**31))
    selected=frames if mode=='batch' else frames[-1:]
    window={'schema':schema,'device_id':device,'frames':selected}
    raw=canonical(window);compressed=zlib.compress(raw,6)
    packet={'type':'wheel.telemetry','version':1,'schema':schema,'device_id':identifier(device),'stream_id':identifier(stream),
        'packet_seq':seq,'mode':mode,'window_start_unix_ms':start_ms,'window_end_unix_ms':end_ms,
        'source_count':len(frames),'sample_count':len(selected),'codec':'zlib+base64','raw_bytes':len(raw),'compressed_bytes':len(compressed),
        'crc32':f'{zlib.crc32(raw)&0xffffffff:08x}','payload':base64.b64encode(compressed).decode()}
    wire=canonical(packet)
    if len(wire)>60000:raise ValueError('UDP JSON exceeds 60000 bytes; retained locally, not sent')
    return wire

def decode_window(wire):
    if not 1<=len(wire)<=60000:raise ValueError('invalid UDP size')
    packet=json.loads(wire)
    if not isinstance(packet,dict):raise ValueError('envelope must be an object')
    if packet.get('type')!='wheel.telemetry' or packet.get('version')!=1 or packet.get('schema') not in (SCHEMA,CUBLI_SCHEMA) or packet.get('codec')!='zlib+base64':raise ValueError('unsupported envelope')
    identifier(packet['device_id']);identifier(packet['stream_id'])
    if type(packet['packet_seq']) is not int or not 0<=packet['packet_seq']<2**63:raise ValueError('packet_seq invalid')
    for k in ('source_count','sample_count'):
        if type(packet[k]) is not int or not 0<=packet[k]<=256:raise ValueError('invalid count')
    if packet['mode'] not in ('batch','latest') or not 0<=packet['window_start_unix_ms']<packet['window_end_unix_ms']:raise ValueError('mode/window invalid')
    compressed=base64.b64decode(packet['payload'],validate=True)
    if len(compressed)!=packet['compressed_bytes']:raise ValueError('compressed length mismatch')
    decoder=zlib.decompressobj()
    try:raw=decoder.decompress(compressed,MAX_RAW+1)
    except zlib.error as exc:raise ValueError('invalid zlib data') from exc
    if len(raw)>MAX_RAW or not decoder.eof or decoder.unused_data or decoder.unconsumed_tail:raise ValueError('invalid or oversized zlib stream')
    if len(raw)!=packet['raw_bytes'] or packet['crc32']!=f'{zlib.crc32(raw)&0xffffffff:08x}':raise ValueError('raw size/CRC mismatch')
    window=json.loads(raw)
    if not isinstance(window,dict):raise ValueError('window must be an object')
    if window.get('schema')!=packet['schema'] or window.get('device_id')!=packet['device_id']:raise ValueError('window/envelope mismatch')
    frames=window['frames']
    if not isinstance(frames,list) or len(frames)!=packet['sample_count']:raise ValueError('sample count mismatch')
    if packet['mode']=='batch' and packet['source_count']!=len(frames):raise ValueError('lossless count mismatch')
    if packet['mode']=='latest' and len(frames)!=(1 if packet['source_count'] else 0):raise ValueError('latest count mismatch')
    for f in frames:
        validate_frame(f)
        if f['device_id']!=packet['device_id'] or f['schema']!=packet['schema']:raise ValueError('device/schema mismatch')
    return packet,frames
