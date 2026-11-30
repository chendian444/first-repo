import json,socket,sys,unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1];sys.path.insert(0,str(ROOT));sys.path.insert(0,str(ROOT/'console'))
from cubli import StatusAdapter,read_capture
from protocol import CUBLI_SCHEMA,canonical,encode_window,decode_window,validate_status
from service import State
from telemetry_forward import StatusForwarder

class CubliTest(unittest.TestCase):
    def test_pcap_and_jsonl_bytes_and_timestamps(self):
        a=read_capture(ROOT/'captures/cubli_raw_20261130_161835.jsonl');b=read_capture(ROOT/'captures/cubli_raw_20261130_161835.pcap')
        self.assertEqual(len(a),4546);self.assertEqual(len(a),len(b))
        for (t,w),(u,v) in zip(a,b):self.assertEqual(w,v);self.assertGreaterEqual(u-t,0);self.assertLess(u-t,.001001)
    def test_all_capture_fields_lossless_and_window_order(self):
        rows=read_capture(ROOT/'captures/cubli_raw_20261130_161835.jsonl');adapter=StatusAdapter(origin='replay');result=[];sizes=[]
        for offset in range(0,len(rows),30):
            docs=[json.loads(w) for _,w in rows[offset:offset+30]];frames=[adapter.convert(d) for d in docs]
            wire=encode_window(frames,'wheel-01','capture',offset,1000+offset,2000+offset)
            packet,out=decode_window(wire);self.assertEqual(packet['schema'],CUBLI_SCHEMA)
            self.assertEqual([f['seq'] for f in out],sorted(d['seq'] for d in docs))
            result.extend(f['source_status'] for f in out);sizes.append(len(wire))
        self.assertEqual(canonical(sorted(result,key=lambda d:d['seq'])),canonical(sorted([json.loads(w) for _,w in rows],key=lambda d:d['seq'])))
        self.assertEqual(len(result),4546);self.assertLess(max(sizes),60000)
    def test_valid_stale_and_reordered_samples(self):
        doc=json.loads(read_capture(ROOT/'captures/cubli_raw_20261130_161835.jsonl')[0][1]);a=StatusAdapter();state=State('receive')
        f=a.convert(doc)
        with state.lock:state.samples([f])
        self.assertTrue(state.snapshot()['online'])
        bad=dict(doc,seq=doc['seq']+1,valid=False,age_ms=-1);invalid=a.convert(bad)
        with state.lock:state.samples([invalid])
        self.assertFalse(state.snapshot()['online']);self.assertEqual(state.latest['source_status'],bad)
        stale=a.convert(dict(doc,seq=doc['seq']+2,age_ms=201))
        with state.lock:state.samples([stale,f])
        self.assertEqual(state.latest['seq'],stale['seq']);self.assertFalse(state.snapshot()['online'])
        self.assertEqual(state.snapshot()['channels'][5][2],'rpm')
        self.assertRaises(ValueError,validate_status,dict(doc,valid=1))
        self.assertRaises(ValueError,validate_status,dict(doc,gx=float('nan')))
    def test_sequence_wrap_and_restart_inference(self):
        doc=json.loads(read_capture(ROOT/'captures/cubli_raw_20261130_161835.jsonl')[0][1]);a=StatusAdapter()
        before=a.convert(dict(doc,seq=0xffffffff,up_ms=0xfffffff0));after=a.convert(dict(doc,seq=0,up_ms=20))
        self.assertEqual(before['boot_id'],after['boot_id'])
        _,out=decode_window(encode_window([after,before],'wheel-01','wrap',0,1000,2000));self.assertEqual([f['seq'] for f in out],[0xffffffff,0])
        previous=a.convert(dict(doc,seq=2000,up_ms=60000));restart=a.convert(dict(doc,seq=0,up_ms=1));self.assertNotEqual(previous['boot_id'],restart['boot_id'])
    def test_console_forward_preserves_actual_datagram(self):
        sock=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);sock.bind(('127.0.0.1',0));sock.settimeout(1)
        forward=StatusForwarder();forward.enabled=True;forward.target=sock.getsockname();wire=read_capture(ROOT/'captures/cubli_raw_20261130_161835.jsonl')[0][1]
        try:forward.forward(wire);self.assertEqual(sock.recvfrom(4096)[0],wire);self.assertEqual(forward.errors,0)
        finally:forward.sock.close();sock.close()
if __name__=='__main__':unittest.main()
