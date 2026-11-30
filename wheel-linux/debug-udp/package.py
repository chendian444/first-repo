"""Package the standalone module; exclude runtime, caches and local credentials."""
from pathlib import Path
import argparse
import hashlib
import zipfile

ROOT=Path(__file__).resolve().parent
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--output',type=Path,default=ROOT.parents[1]/'deliverables/cubli-json-udp-30hz-1hz-v1.1.zip')
args=parser.parse_args()
target=args.output.resolve()
if target==ROOT or ROOT in target.parents:
    raise SystemExit('output must be outside the module')
target.parent.mkdir(parents=True,exist_ok=True)
files=[]
for path in sorted(ROOT.rglob('*')):
    rel=path.relative_to(ROOT)
    if not path.is_file() or any(p in ('runtime','__pycache__','.venv','node_modules','.git') for p in rel.parts):continue
    if path.name=='WiFiCredentials.h' or path.suffix in ('.pyc','.zip'):continue
    if path.is_symlink():raise SystemExit('refusing symlink '+str(rel))
    files.append((path,rel))
with zipfile.ZipFile(target,'w',compression=zipfile.ZIP_DEFLATED,compresslevel=9) as archive:
    for path,rel in files:
        info=zipfile.ZipInfo('debug-udp/'+rel.as_posix(),(2026,11,30,0,0,0))
        info.compress_type=zipfile.ZIP_DEFLATED
        info.external_attr=0o100644<<16
        archive.writestr(info,path.read_bytes())
with zipfile.ZipFile(target) as archive:
    if archive.testzip():raise SystemExit('archive integrity failure')
digest=hashlib.sha256(target.read_bytes()).hexdigest()
target.with_suffix('.zip.sha256').write_text(f'{digest}  {target.name}\n',encoding='ascii')
print(f'{target}: {len(files)} files, {target.stat().st_size} bytes, SHA256 {digest}')
