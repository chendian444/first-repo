"""Build a complete Java+Vue original-system release with ready-to-run artifacts."""
import argparse,hashlib,json,zipfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
p=argparse.ArgumentParser(description=__doc__);p.add_argument('--output',type=Path,default=ROOT.parents[1]/'deliverables/data-compress-wheel-unified-v2.3.zip');a=p.parse_args()
jar=ROOT/'backend/target/data-compress-control-system-v5-5.0.0.jar'
if not jar.exists() or not (ROOT/'frontend/dist/index.html').exists():raise SystemExit('Build backend JAR and frontend dist first')
paths={}
for dirname in ('backend/src','backend/sample-data','frontend/src','frontend/public','frontend/dist','bridge/src','bridge/test','bridge/node_modules','tools','replay-tests'):
 base=ROOT/dirname
 if not base.exists():continue
 for f in base.rglob('*'):
  if f.is_file() and '__pycache__' not in f.parts and f.suffix!='.pyc':paths[f.relative_to(ROOT).as_posix()]=f
for filename in ('backend/pom.xml','backend/settings-example.xml','frontend/package.json','frontend/package-lock.json','frontend/index.html','frontend/tsconfig.json','frontend/tsconfig.app.json','frontend/tsconfig.node.json','frontend/vite.config.ts','bridge/package.json','bridge/package-lock.json','start-system.bat','start-system.ps1','start-system.sh','start-receiver.bat','start-receiver.sh','README-实时遥测操作步骤.md'):
 f=ROOT/filename
 if f.exists():paths[filename]=f
paths['runtime/wheel-replay-system.jar']=jar
out=a.output.resolve();out.parent.mkdir(parents=True,exist_ok=True)
manifest={}
with zipfile.ZipFile(out,'w',compression=zipfile.ZIP_DEFLATED,compresslevel=6) as archive:
 for name,f in sorted(paths.items()):
  if f.is_symlink():raise SystemExit('Unexpected symlink '+name)
  data=f.read_bytes()
  if name.endswith(('.bat','.ps1')):data=data.replace(b'\r\n',b'\n').replace(b'\n',b'\r\n')
  info=zipfile.ZipInfo('DataCompress_System/'+name,(2026,11,30,0,0,0));info.compress_type=zipfile.ZIP_DEFLATED;info.external_attr=(0o100755 if name.endswith('.sh') else 0o100644)<<16
  archive.writestr(info,data);manifest[name]=hashlib.sha256(data).hexdigest()
 archive.writestr('DataCompress_System/RELEASE-SHA256.json',json.dumps(manifest,sort_keys=True,indent=2))
with zipfile.ZipFile(out) as z:
 if z.testzip():raise SystemExit('ZIP CRC error')
digest=hashlib.sha256(out.read_bytes()).hexdigest();out.with_suffix('.zip.sha256').write_text(f'{digest}  {out.name}\n')
print(f'{out}: {len(paths)} files, {out.stat().st_size} bytes, SHA256 {digest}')
