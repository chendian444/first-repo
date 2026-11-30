"""Start a local replay/live telemetry stack with the same checked Python interpreter."""
import argparse,json,subprocess,sys,time,urllib.request,webbrowser,os
from pathlib import Path
ROOT=Path(__file__).resolve().parent

def ready(child,port):
    deadline=time.monotonic()+10
    while time.monotonic()<deadline:
        if child.poll() is not None:raise RuntimeError('Service exited; read its error above.')
        try:
            with urllib.request.urlopen(f'http://127.0.0.1:{port}/api/status',timeout=.4) as r:
                json.load(r)
            time.sleep(.1)
            if child.poll() is not None:raise RuntimeError('New service failed; an old instance may own the port.')
            return
        except (OSError,ValueError):time.sleep(.1)
    raise RuntimeError(f'No ready HTTP service on {port}')

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('mode',choices=['replay','live']);p.add_argument('--no-browser',action='store_true');a=p.parse_args();children=[]
    try:
        for role,udp,web in [('receive',9020,9030),('relay',9010,9031)]:
            cmd=[sys.executable,'-u','service.py',role,'--udp-port',str(udp),'--web-port',str(web),'--input-format','cubli','--origin','replay' if a.mode=='replay' else 'hardware']
            child=subprocess.Popen(cmd,cwd=ROOT);children.append(child);ready(child,web)
        if not a.no_browser and (os.name=='nt' or os.environ.get('DISPLAY')):webbrowser.open('http://127.0.0.1:9030')
        print('Ready: http://127.0.0.1:9030 (receive), :9031 (compression). Ctrl+C stops this stack.',flush=True)
        if a.mode=='replay':
            print('Captured hardware data, replay source. No RC or motor command is sent.',flush=True)
            producer=subprocess.Popen([sys.executable,'-u','replay_capture.py'],cwd=ROOT);children.append(producer)
            while producer.poll() is None:
                if any(c.poll() is not None for c in children[:2]):raise RuntimeError('Telemetry service stopped')
                time.sleep(.2)
            if producer.returncode:raise RuntimeError('Replay failed')
            print('Replay complete. Waiting for final 1Hz window; pages remain open until Ctrl+C.',flush=True)
        else:print('Start supplied console/run.bat separately. It owns UDP8008 and mirrors status to UDP9010.',flush=True)
        while all(c.poll() is None for c in children[:2]):time.sleep(.3)
    except KeyboardInterrupt:pass
    finally:
        for child in reversed(children):
            if child.poll() is None:child.terminate()
        for child in children:
            try:child.wait(timeout=3)
            except subprocess.TimeoutExpired:child.kill();child.wait()
if __name__=='__main__':main()
