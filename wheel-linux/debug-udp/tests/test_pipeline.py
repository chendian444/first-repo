import base64
import json
import math
from pathlib import Path
import socket
import struct
import sys
import tempfile
import threading
import time
import unittest
import urllib.request
import zlib
ROOT=Path(__file__).resolve().parents[1];sys.path.insert(0,str(ROOT))
from protocol import SCHEMA,KEYS,canonical,validate_frame,encode_window,decode_window,MAX_RAW
from service import State,Relay,Receiver,WebHandler,ThreadingHTTPServer
from source import frame,UART66

def sample(seq=0):return frame('wheel-01','boot-one',seq,[math.sin(seq/30+i) for i in range(16)],seq*33)

class PipelineTest(unittest.TestCase):
    def test_lossless_batch_latest_and_schema(self):
        values=[sample(i) for i in range(30)];values[0]['values']['gyro_x']=-0.0
        wire=encode_window(values,'wheel-01','stream-one',0,1000,2000)
        p,decoded=decode_window(wire);self.assertEqual(canonical(decoded),canonical(values));self.assertEqual(p['sample_count'],30)
        self.assertEqual(struct.pack('<d',decoded[0]['values']['gyro_x']),struct.pack('<d',-0.0))
        latest,frames=decode_window(encode_window(values,'wheel-01','stream-one',1,2000,3000,'latest'))
        self.assertEqual(latest['source_count'],30);self.assertEqual(frames,[values[-1]])
        gateway=sample();gateway['device_ms']=None;gateway['sequence_origin']='gateway_parsed_frame';gateway['time_origin']='gateway_received';gateway['gateway_ms']=123
        validate_frame(gateway);self.assertEqual(decode_window(encode_window([gateway],'wheel-01','gateway-stream',0,1000,2000))[1],[gateway])
        bad=sample();bad['schema']='legacy16';self.assertRaises(ValueError,validate_frame,bad)
        bad=sample();bad['values']['gyro_x']=float('nan');self.assertRaises(ValueError,validate_frame,bad)
        bad=sample();bad['values']['battery_v']=3;self.assertRaises(ValueError,validate_frame,bad)
    def test_corruption_and_bounded_decompression(self):
        for malformed in (b'null',b'[]',b'42'):
            self.assertRaises(ValueError,decode_window,malformed)
        wire=encode_window([sample()],'wheel-01','stream-one',0,1000,2000);p=json.loads(wire)
        p['crc32']='00000000';self.assertRaises(ValueError,decode_window,canonical(p))
        p=json.loads(wire);p['payload']=base64.b64encode(b'invalid-zlib').decode();p['compressed_bytes']=len(b'invalid-zlib')
        self.assertRaises(ValueError,decode_window,canonical(p))
        p=json.loads(wire);body=zlib.compress(b'x'*(MAX_RAW+1));p['payload']=base64.b64encode(body).decode();p['compressed_bytes']=len(body)
        self.assertRaises(ValueError,decode_window,canonical(p))
    def test_uart66_full_mapping_and_fragmentation(self):
        raw=struct.pack('<16f',*range(1,17));good=b'\x23'+raw+bytes([sum(raw)&255]);bad=good[:-1]+bytes([(good[-1]+1)&255])
        parser=UART66();values=[];data=b'junk'+bad+good+good
        for i in range(0,len(data),7):values+=parser.feed(data[i:i+7])
        self.assertEqual(values,[tuple(range(1,17))]*2);self.assertGreater(parser.invalid,0)
        f=frame('wheel-01','uart-boot',0,values[0],origin='hardware');validate_frame(f)
        self.assertEqual(f['values']['controlout_m1'],12);self.assertIsNone(f['device_ms']);self.assertEqual(f['sequence_origin'],'host_parsed_frame')
    def test_duplicate_conflict_and_late_packet_do_not_roll_back_latest(self):
        with tempfile.TemporaryDirectory() as tmp:
            state=State('receive');receiver=Receiver('127.0.0.1',0,state,tmp)
            try:
                first=encode_window([sample(1)],'wheel-01','stream-one',1,1000,2000);receiver.ingest(first);receiver.ingest(first)
                self.assertEqual(state.counts['duplicate'],1);self.assertEqual(state.counts['accepted'],1)
                receiver.ingest(encode_window([sample(3)],'wheel-01','stream-one',3,3000,4000))
                receiver.ingest(encode_window([sample(2)],'wheel-01','stream-one',2,2000,3000))
                self.assertEqual(state.latest['seq'],3);self.assertEqual(state.counts['latePackets'],1)
                self.assertRaises(ValueError,receiver.ingest,encode_window([sample(99)],'wheel-01','stream-one',1,1000,2000))
            finally:receiver.sock.close();receiver.log.close()
    def test_actual_udp_30hz_to_1hz_and_http(self):
        with tempfile.TemporaryDirectory() as tmp:
            receive_state=State('receive');receiver=Receiver('127.0.0.1',0,receive_state,Path(tmp)/'receive')
            relay_state=State('relay');relay=Relay('127.0.0.1',0,('127.0.0.1',receiver.port),relay_state,Path(tmp)/'relay')
            web=ThreadingHTTPServer(('127.0.0.1',0),WebHandler);web.state=receive_state
            threads=[threading.Thread(target=x,daemon=True) for x in (receiver.run,relay.run,web.serve_forever)]
            for t in threads:t.start()
            source=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);inputs=[sample(i) for i in range(90)];start=time.monotonic()
            try:
                for malformed in (b'null',b'[]',b'42'):
                    source.sendto(malformed,('127.0.0.1',receiver.port))
                for i,f in enumerate(inputs):
                    source.sendto(canonical(f),('127.0.0.1',relay.port));time.sleep(max(0,start+(i+1)/30-time.monotonic()))
                deadline=time.monotonic()+3
                while receive_state.counts['accepted']<90 and time.monotonic()<deadline:time.sleep(.03)
                self.assertEqual(receive_state.counts['accepted'],90);self.assertEqual(relay_state.counts['invalid'],0)
                self.assertEqual(receive_state.counts['invalid'],3)
                with urllib.request.urlopen(f'http://127.0.0.1:{web.server_port}/api/status') as r:status=json.load(r)
                self.assertEqual(status['latest']['seq'],89);self.assertEqual(len(status['history']),90)
                self.assertEqual(status['channels'][11][0],'controlout_m1')
                self.assertTrue(all(700<v<1300 for v in status['packetIntervalsMs']),status['packetIntervalsMs'])
            finally:
                source.close();relay_state.stopped.set();receive_state.stopped.set()
                for t in threads[:2]:t.join(timeout=3)
                web.shutdown();web.server_close();threads[-1].join()
            wires=[line.encode() for line in Path(receiver.log.name).read_text().splitlines()]
            decoded=[];windows=[]
            for wire in wires:
                p,f=decode_window(wire);decoded+=f;windows.append(p)
            self.assertEqual(canonical(decoded),canonical(inputs))
            for a,b in zip(windows,windows[1:]):self.assertEqual(b['window_end_unix_ms']-a['window_end_unix_ms'],1000)
            self.assertTrue(all(p['mode']=='batch' for p in windows))
            report={'inputFrames':90,'inputNominalHz':30,'logicalWindowSeconds':1,'receivedFrames':len(decoded),'allJSONValuesExact':True,
                'UDPWindows':len(windows),'countsPerWindow':[p['sample_count'] for p in windows],
                'datagramBytes':[len(w) for w in wires],'compressedBytes':[p['compressed_bytes'] for p in windows],
                'rawJSONBytes':[p['raw_bytes'] for p in windows],'observedReceiveIntervalsMs':[(b-a)*1000 for a,b in zip(receive_state.packet_times,list(receive_state.packet_times)[1:])],'syntheticInput':True,'hardwareTested':False}
            (ROOT/'evidence/e2e-result.json').write_text(json.dumps(report,indent=2))

if __name__=='__main__':unittest.main(verbosity=2)
