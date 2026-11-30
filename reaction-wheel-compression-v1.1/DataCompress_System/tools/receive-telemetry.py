"""Optional live UDP receiver for the original system's telemetry v2. No output files."""
import argparse,base64,bz2,datetime,json,lzma,socket,zlib,hashlib
MAX_RAW=262144

def decode(wire):
    if len(wire)>60000:raise ValueError('UDP too large')
    p=json.loads(wire)
    if p['type']!='cubli.telemetry' or p['version']!=2 or p['schema']!='cubli.tm.window.v2':raise ValueError('wrong protocol')
    if type(p['rawBytes']) is not int or not 0<=p['rawBytes']<=MAX_RAW:raise ValueError('raw limit')
    data=base64.b64decode(p['payload'],validate=True)
    if len(data)!=p['compressedBytes']:raise ValueError('compressed length')
    algorithm=p['algorithm']
    if algorithm in ('DEFLATE','GZIP'):
        d=zlib.decompressobj(15 if algorithm=='DEFLATE' else 31);raw=d.decompress(data,MAX_RAW+1)
        if not d.eof or d.unconsumed_tail or d.unused_data:raise ValueError('invalid zlib/gzip stream')
    elif algorithm=='BZIP2':
        d=bz2.BZ2Decompressor();raw=d.decompress(data,max_length=MAX_RAW+1)
        if not d.eof or d.unused_data:raise ValueError('invalid BZIP2')
    elif algorithm=='LZMA':
        d=lzma.LZMADecompressor(memlimit=128*1024*1024);raw=d.decompress(data,max_length=MAX_RAW+1)
        if not d.eof or d.unused_data:raise ValueError('invalid XZ/LZMA2')
    elif algorithm=='NONE':raw=data
    else:raise ValueError('unsupported algorithm')
    if len(raw)!=p['rawBytes'] or len(raw)>MAX_RAW or f'{zlib.crc32(raw)&0xffffffff:08x}'!=p['crc32']:raise ValueError('raw length/CRC')
    body=json.loads(raw)
    if body['runId']!=p['runId'] or len(body['frames'])!=p['sampleCount']:raise ValueError('window metadata')
    p["_computedSha256"]=hashlib.sha256(raw).hexdigest()
    if p.get("sha256")!=p["_computedSha256"]:raise ValueError("SHA256 mismatch")
    return p,body['frames']

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--bind',default='127.0.0.1');parser.add_argument('--port',type=int,default=19022);a=parser.parse_args()
    with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as sock:
        sock.bind((a.bind,a.port));print(f'Live telemetry UDP {a.bind}:{a.port}',flush=True)
        try:
            while True:
                wire,source=sock.recvfrom(65535)
                try:
                    p,frames=decode(wire)
                    print(datetime.datetime.now(datetime.timezone.utc).isoformat(),f'packet={p["packetSeq"]} {p["algorithm"]}/{p["level"]} samples={len(frames)} UDP={len(wire)}B from={source}',flush=True)
                    ack={'type':'cubli.receipt','runId':p['runId'],'packetSeq':p['packetSeq'],'sha256':p['_computedSha256'],'decompressionMillis':0}
                    sock.sendto(json.dumps(ack).encode(),source)
                    if frames:print(json.dumps(frames[-1]['status'],ensure_ascii=False),flush=True)
                except (ValueError,KeyError,TypeError,lzma.LZMAError,EOFError) as e:print('Rejected:',str(e),flush=True)
        except KeyboardInterrupt:pass
if __name__=='__main__':main()
