"""Build Orla CWS with the published ARM64 browser engine. Run from the repo root."""
import hashlib
import os
import shutil
import struct
import subprocess
import sys
import urllib.request
from pathlib import Path
from zipfile import ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
x64 = '--x86_64' in sys.argv
WORK = ROOT / '.work' / ('titan-x64' if x64 else 'titan')
OUT = ROOT / 'entrega'
SDK = Path(os.environ.get('ANDROID_HOME', Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk'))
TOOLS = SDK / 'build-tools/36.0.0'
KEY = Path.home() / '.android/orla'
APK = WORK / 'base.apk'
BASE = 'https://github.com/jqssun/android-titanium-browser/releases/download/v159.0.8154.58/159.0.8154.58-1796816828-arm64-v8a.apk'
HASH = '786604622d801b4cca6977e90c86448d62e34f09c9d76c9fcf6084f70d31d5de'
PACKAGE = 'br.com.orla.chromiumapp'
if x64:
    BASE = 'https://github.com/zDProj/android-titanium-browser-x86_64/releases/download/v158.0.8127.42/158.0.8127.42-1795537738-x86_64.apk'
    HASH = '1de3af2a675c9c985aa8b242762c329e5288f92202f23c1a8b1a021104e96a1e'
NAME = b'Orla CWS'
WORK.mkdir(exist_ok=True, parents=True)
OUT.mkdir(exist_ok=True)
if not APK.exists():
    urllib.request.urlretrieve(BASE, APK)
with APK.open('rb') as f:
    if hashlib.file_digest(f, 'sha256').hexdigest() != HASH:
        raise ValueError("Unexpected upstream APK hash")
def run(tool, *args):
    subprocess.run([str(TOOLS / tool), *map(str, args)], check=True)

run('apksigner.bat', 'verify', APK)
# Compile the original Orla artwork and use the existing foreground drawable ID.
res = WORK / 'icon/res'
(res / 'drawable').mkdir(parents=True, exist_ok=True)
(res / 'mipmap-anydpi-v26').mkdir(parents=True, exist_ok=True)
shutil.copyfile(ROOT / 'app/src/main/res/drawable/orla.xml', res / 'drawable/orla.xml')
(res / 'mipmap-anydpi-v26/icon.xml').write_text("""<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
  <background><shape android:shape="rectangle"><solid android:color="#006452"/></shape></background>
  <foreground android:drawable="@drawable/orla"/>
  <monochrome android:drawable="@drawable/orla"/>
</adaptive-icon>""",encoding='utf-8')
manifest = WORK / 'icon/AndroidManifest.xml'
manifest.write_text('<manifest package="br.com.orla.icons"/>', encoding='utf-8')
run('aapt2.exe', 'compile', '--dir', res, '-o', WORK/'icons.zip')
run('aapt2.exe', 'link', '-I', SDK/'platforms/android-37.2/android.jar', '--manifest', manifest,
    '--min-sdk-version','29', '-o', WORK/'icons.apk', WORK/'icons.zip')
with ZipFile(WORK/'icons.apk') as icon:
    vector = icon.read('res/drawable/orla.xml')
    adaptive = icon.read('res/mipmap-anydpi-v26/icon.xml')
    ref = struct.pack('<I',0x7f010000)
    if adaptive.count(ref) != 2:
        raise ValueError('Check drawable reference IDs')
    adaptive = adaptive.replace(ref, struct.pack('<I',0x7f090730 if x64 else 0x7f090745))

def identity(data):
    old = 'io.github.jqssun.helium'.encode('utf-16-le')
    new = PACKAGE.encode('utf-16-le')
    if len(new) != len(old) or old not in data:
        raise ValueError('Unexpected package table')
    return data.replace(old, new)

unsigned = WORK/'unsigned.apk'
aligned = WORK/'aligned.apk'
with ZipFile(APK) as base, ZipFile(unsigned,'w',allowZip64=True) as target:
    for item in base.infolist():
        name = item.filename
        if name.startswith('META-INF/') and name.endswith(('.MF','.SF','.RSA')):
            continue
        dst = ZipInfo(name, item.date_time)
        dst.compress_type = item.compress_type
        dst.external_attr = item.external_attr
        if name == 'AndroidManifest.xml':
            target.writestr(dst, identity(base.read(item)))
        elif name == 'resources.arsc':
            # Only change the standalone app name, keeping upstream attribution intact.
            data = identity(base.read(item))
            label = b'\x08\x08Titanium\x00'
            if label not in data or len(NAME) != 8:
                raise ValueError('Unexpected string pool')
            target.writestr(dst, data.replace(label, b'\x08\x08' + NAME + b'\x00'))
        elif name in ('res/r21.xml','res/BJ.xml'):
            target.writestr(dst, adaptive)
        elif name == 'res/wq.xml':
            target.writestr(dst, vector)
        else:
            with base.open(item) as src, target.open(dst,'w') as out:
                shutil.copyfileobj(src,out,1024*1024)
run('zipalign.exe','-f','-P','16','4',unsigned,aligned)
result = OUT/('Orla-CWS-x86_64.apk' if x64 else 'Orla-CWS-arm64-v8a.apk')
run('apksigner.bat','sign','--ks',KEY/'orla.p12','--ks-key-alias','orla','--ks-pass',
    'file:'+str(KEY/'password'),'--v4-signing-enabled','false','--out',result,aligned)
run('apksigner.bat','verify','--print-certs',result)
run('zipalign.exe','-c','-P','16','4',result)
print(result, result.stat().st_size)
