"""Repackage a pinned Titanium release without recompiling the engine."""
import hashlib
import shutil
import struct
import subprocess
import sys
import urllib.request
from pathlib import Path
from zipfile import ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
from verify_update import CWS, MINIMUM, build_tools, sdk_root, signer, verify_release, verify_signature

x64 = '--x86_64' in sys.argv
ABI = 'x86_64' if x64 else 'arm64-v8a'
WORK = ROOT / '.work' / ('titan-x64' if x64 else 'titan')
OUT = ROOT / 'entrega' / '1.1'
SDK = sdk_root()
TOOLS = build_tools()
KEY = Path.home() / '.android/orla'
APK = WORK / 'base.apk'
BASE = 'https://github.com/jqssun/android-titanium-browser/releases/download/v159.0.8154.58/159.0.8154.58-1796816828-arm64-v8a.apk'
HASH = '786604622d801b4cca6977e90c86448d62e34f09c9d76c9fcf6084f70d31d5de'
CERT = '095540494d53f48ca051bc86c392c46edb29725da5592bd8af3c3d027b3166bb'
VERSION = 815405874
if x64:
    BASE = 'https://github.com/zDProj/android-titanium-browser-x86_64/releases/download/v158.0.8127.42/158.0.8127.42-1795537738-x86_64.apk'
    HASH = '1de3af2a675c9c985aa8b242762c329e5288f92202f23c1a8b1a021104e96a1e'
    CERT = '9c371ce3a0de6c1ac257491504795f18241005b2b606a925d5d68f418b337b16'
    VERSION = 812704279
NAME = b'Orla CWS'
WORK.mkdir(exist_ok=True, parents=True)
OUT.mkdir(exist_ok=True)
source = APK if APK.exists() else APK.with_suffix('.download')
if source != APK:
    urllib.request.urlretrieve(BASE, source)
with source.open('rb') as f:
    if hashlib.file_digest(f, 'sha256').hexdigest() != HASH:
        raise ValueError("Unexpected upstream APK hash")
verify_signature(source, CERT)
if source != APK:
    source.replace(APK)
def run(tool, *args):
    subprocess.run([str(TOOLS / tool), *map(str, args)], check=True)

# Keep the new resource directory separate from previous vector builds.
res = WORK / 'fox/res'
(res / 'drawable-nodpi').mkdir(parents=True, exist_ok=True)
(res / 'mipmap-anydpi-v26').mkdir(parents=True, exist_ok=True)
shutil.copyfile(ROOT / 'app/src/main/res/drawable-nodpi/fox.png', res / 'drawable-nodpi/fox.png')
(res / 'mipmap-anydpi-v26/icon.xml').write_text("""<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
  <background><shape android:shape="rectangle"><solid android:color="#07091B"/></shape></background>
  <foreground><inset android:drawable="@drawable/fox" android:inset="17%"/></foreground>
  <monochrome><inset android:drawable="@drawable/fox" android:inset="17%"/></monochrome>
</adaptive-icon>""",encoding='utf-8')
manifest = WORK / 'fox/AndroidManifest.xml'
manifest.write_text('<manifest package="br.com.orla.icons"/>', encoding='utf-8')
run('aapt2.exe', 'compile', '--dir', res, '-o', WORK/'icons.zip')
run('aapt2.exe', 'link', '-I', SDK/'platforms/android-37.2/android.jar', '--manifest', manifest,
    '--min-sdk-version','29', '-o', WORK/'icons.apk', WORK/'icons.zip')
with ZipFile(WORK/'icons.apk') as icon:
    [filename] = [path for path in icon.namelist() if path.endswith('/fox.png')]
    logo = icon.read(filename)
    adaptive = icon.read('res/mipmap-anydpi-v26/icon.xml')
    ref = struct.pack('<I',0x7f010000)
    if adaptive.count(ref) != 2:
        raise ValueError('Check drawable reference IDs')
    adaptive = adaptive.replace(ref, struct.pack('<I',0x7f090730 if x64 else 0x7f090745))

def identity(data):
    old = 'io.github.jqssun.helium'.encode('utf-16-le')
    new = CWS.encode('utf-16-le')
    if len(new) != len(old) or old not in data:
        raise ValueError('Unexpected package table')
    return data.replace(old, new)

def update_manifest(data):
    # Both pinned manifests encode versionCode as a single typed decimal integer.
    before = struct.pack('<HBBI', 8, 0, 16, VERSION)
    after = struct.pack('<HBBI', 8, 0, 16, MINIMUM[CWS][ABI])
    if data.count(before) != 1:
        raise ValueError('Unexpected versionCode representation')
    return identity(data).replace(before, after)

unsigned = WORK/'unsigned.apk'
aligned = WORK/'aligned.apk'
with ZipFile(APK) as base, ZipFile(unsigned,'w',allowZip64=True) as target:
    if 'res/wq.png' in base.namelist() or 'res/wq.xml' not in base.namelist():
        raise ValueError('Unexpected icon paths')
    for item in base.infolist():
        name = item.filename
        if name.startswith('META-INF/') and name.endswith(('.MF','.SF','.RSA')):
            continue
        dst = ZipInfo(name, item.date_time)
        dst.compress_type = item.compress_type
        dst.external_attr = item.external_attr
        if name == 'AndroidManifest.xml':
            target.writestr(dst, update_manifest(base.read(item)))
        elif name == 'resources.arsc':
            # Only change the standalone app name, keeping upstream attribution intact.
            data = identity(base.read(item))
            label = b'\x08\x08Titanium\x00'
            if label not in data or len(NAME) != 8 or data.count(b'res/wq.xml') != 1:
                raise ValueError('Unexpected string pool')
            data = data.replace(b'res/wq.xml', b'res/wq.png')
            target.writestr(dst, data.replace(label, b'\x08\x08' + NAME + b'\x00'))
        elif name in ('res/r21.xml','res/BJ.xml'):
            target.writestr(dst, adaptive)
        elif name == 'res/wq.xml':
            dst.filename = 'res/wq.png'
            target.writestr(dst, logo)
        else:
            with base.open(item) as src, target.open(dst,'w') as out:
                shutil.copyfileobj(src,out,1024*1024)
run('zipalign.exe','-f','-P','16','4',unsigned,aligned)
result = OUT / f'Orla-CWS-{ABI}.apk'
candidate = WORK / 'signed.apk'
signer('sign','--ks',KEY/'orla.p12','--ks-key-alias','orla','--ks-pass',
       'file:'+str(KEY/'password'),'--v4-signing-enabled','false','--out',candidate,aligned)
run('zipalign.exe','-c','-P','16','4',candidate)
if verify_release(candidate, CWS, ABI, VERSION) != MINIMUM[CWS][ABI]:
    raise ValueError('Unexpected signed versionCode')
candidate.replace(result)
print(result, result.stat().st_size)
