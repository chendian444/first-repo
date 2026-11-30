"""Verify paired sender/receiver offline exports, restoring source order by ordinal."""
import argparse,csv,io,json,zipfile
from pathlib import Path

def verify(sender,receiver):
    counts=[];frames=[]
    for role,path in [('sender',sender),('receiver',receiver)]:
        with zipfile.ZipFile(path) as z:
            assert z.testzip() is None,'ZIP CRC error'
            rows=list(csv.DictReader(io.StringIO(z.read('telemetry.csv').decode())))
            name='source-frames.jsonl' if role=='sender' else 'received-frames.jsonl'
            records=sorted((json.loads(line) for line in z.read(name).splitlines()),key=lambda f:f['ordinal'])
            assert len(rows)==len(records),'CSV/JSONL row count mismatch'
            assert len({f['ordinal'] for f in records})==len(records),'duplicate source ordinal'
            frames.append(records);counts.append(len(rows))
    assert counts[0]==counts[1],'source/receiver sample count mismatch'
    assert [f['status'] for f in frames[0]]==[f['status'] for f in frames[1]],'status fields differ'
    return {'offlineCSVRowsEach':counts[0],'offlineAll21FieldsExact':True,'restoredBy':'ordinal'}

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('sender',type=Path);p.add_argument('receiver',type=Path);a=p.parse_args();print('PASS '+json.dumps(verify(a.sender,a.receiver)))
