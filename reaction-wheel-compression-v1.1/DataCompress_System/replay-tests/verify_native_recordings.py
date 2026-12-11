"""Check original payload text, all native CSV fields and each actual compressed UDP window."""
import argparse,base64,bz2,csv,gzip,hashlib,io,json,lzma,zlib,zipfile,math
from decimal import Decimal
from pathlib import Path


def verify(original,sender,receiver,limit=None,start=0):
    source_bytes=Path(original).read_bytes()
    envelopes=[json.loads(line) for line in source_bytes.splitlines() if line.strip()]
    envelopes=envelopes[start:]
    if limit is not None:envelopes=envelopes[:limit]
    expected=[json.loads(e['payload']) for e in envelopes]
    checks=[]
    for role,file in [('sender',sender),('receiver',receiver)]:
        with zipfile.ZipFile(file) as z:
            assert z.testzip() is None
            rows=sorted(csv.DictReader(io.StringIO(z.read('telemetry.csv').decode())),key=lambda r:int(r['ordinal']))
            name='source-frames.jsonl' if role=='sender' else 'received-frames.jsonl'
            frames=sorted((json.loads(line) for line in z.read(name).splitlines()),key=lambda f:f['ordinal'])
            assert len(rows)==len(frames)==len(expected),(role,len(rows),len(expected))
            for index,(row,frame,raw,status) in enumerate(zip(rows,frames,envelopes,expected)):
                assert frame['ordinal']==index
                assert frame['status']==status and set(frame['status'])==set(status),(role,index,'status')
                assert frame['rawStatusJson']==raw['payload'],(role,index,'raw text')
                assert frame['rawStatusJson'].encode()==bytes.fromhex(raw['hex']),(role,index,'original hex')
                assert frame['statusSchema']==('cubli.status.final21' if 'cmd1' in status else 'cubli.status.native21')
                for key,value in status.items():
                    assert key in row,(role,index,key,'missing CSV column')
                    if isinstance(value,bool):assert row[key]==str(value).lower()
                    elif isinstance(value,(int,float)):assert Decimal(row[key])==Decimal(str(value)),(role,index,key,row[key],value)
                    else:assert row[key]==value
                assert 'ax' not in row and 'pid1' not in row and 'm1' not in row
                if 'cmd1' in status:
                    valid=True
                    for axis in (1,2,3):
                        code=status['cmd'+str(axis)];valid=valid and -127<=code<=128
                        if -127<=code<=128:
                            degrees=0 if code==0 else code/(127 if code<0 else 128)*(180 if axis==2 else 6.5)
                            assert math.isclose(float(row['cmd'+str(axis)+'_deg']),degrees,rel_tol=0,abs_tol=1e-10),(role,index,'angle projection')
                        else:assert row['cmd'+str(axis)+'_deg']==''
                    assert row['cmd_code_valid']==str(valid).lower()

            windows=[json.loads(line) for line in z.read('compressed-udp.jsonl').splitlines()]
            ordinals=[]
            for packet in windows:
                compressed=base64.b64decode(packet['payload'],validate=True)
                assert len(compressed)==packet['compressedBytes']
                decoder={'DEFLATE':zlib.decompress,'GZIP':gzip.decompress,'BZIP2':bz2.decompress,'LZMA':lzma.decompress,'NONE':lambda b:b}[packet['algorithm']]
                body=decoder(compressed)
                assert len(body)==packet['rawBytes']
                assert hashlib.sha256(body).hexdigest()==packet['sha256']
                assert f'{zlib.crc32(body):08x}'==packet['crc32']
                for frame in json.loads(body)['frames']:
                    index=frame['ordinal'];assert frame['status']==expected[index];assert frame['rawStatusJson']==envelopes[index]['payload'];ordinals.append(index)
            assert sorted(ordinals)==list(range(len(expected))),(role,'compressed window loss or duplication')
            checks.append({'role':role,'rows':len(rows),'verifiedCompressedWindows':len(windows)})
    return {'originalSha256':hashlib.sha256(source_bytes).hexdigest(),'offlineCSVRowsEach':len(expected),'all21OriginalFieldsExact':True,'allRawPayloadTextsExact':True,'nativeCSVColumnsAndValuesExact':True,'compressedWindowsCRCAndSHA256Passed':True,'checks':checks}


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('original',type=Path);p.add_argument('sender',type=Path);p.add_argument('receiver',type=Path);p.add_argument('--limit',type=int);p.add_argument('--start',type=int,default=0);a=p.parse_args();print('PASS '+json.dumps(verify(a.original,a.sender,a.receiver,a.limit,a.start)))
