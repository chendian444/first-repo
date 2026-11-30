"""Make a new sketch copy and add the optional receive-only Debug16 UART->UDP JSON hook."""
import argparse
from pathlib import Path
import shutil
p=argparse.ArgumentParser(description=__doc__);p.add_argument('--source',type=Path,required=True);p.add_argument('--output',type=Path,required=True);a=p.parse_args()
source=a.source.resolve();output=a.output.resolve()
if output.exists() or source==output or source in output.parents:raise SystemExit('choose a NEW output outside source')
sketch=source/'ESP32C3_WiFi_RC.ino';text=sketch.read_text(encoding='utf-8-sig')
markers=['static bool wifiOk = false;','  udp.begin(UDP_LISTEN_PORT);','  keepalive_tick();']
if 'Debug16Uplink.h' in text or any(text.count(m)!=1 for m in markers):raise SystemExit('source does not match the prior Wi-Fi sketch; merge hooks manually')
text=text.replace(markers[0],markers[0]+'\n#include "Debug16Uplink.h"')
text=text.replace(markers[1],markers[1]+'\n  debug16_uplink_begin();')
text=text.replace(markers[2],markers[2]+'\n  debug16_uplink_tick();')
shutil.copytree(source,output,ignore=shutil.ignore_patterns('WiFiCredentials.h','build','__pycache__'))
(output/'ESP32C3_WiFi_RC.ino').write_text(text)
shutil.copyfile(Path(__file__).with_name('Debug16Uplink.h'),output/'Debug16Uplink.h')
print('Prepared new sketch:',output)
print('Copy your WiFiCredentials.h locally; it was deliberately excluded. Compile/upload/hardware tests still required.')
