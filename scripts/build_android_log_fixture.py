#!/usr/bin/env python3
"""Build a tiny debug-only log emitter using an existing Android SDK.

This is an optional test fixture, not an Android target of the desktop project.
The live test installs it only on an explicitly selected disposable emulator.
"""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--sdk', type=Path, default=Path(os.environ.get('ANDROID_HOME', Path.home()/'Library/Android/sdk')))
args = parser.parse_args()
sdk = args.sdk.resolve()
versions = [p for p in (sdk/'build-tools').iterdir() if p.is_dir() and re.fullmatch(r'\d+\.\d+\.\d+', p.name)]
assert versions, 'Install Android SDK Build-Tools to build the optional test fixture.'
tools = max(versions, key=lambda p: tuple(map(int, p.name.split('.'))))
platforms = [p for p in (sdk/'platforms').iterdir() if (p/'android.jar').is_file() and re.fullmatch(r'android-\d+(?:\.\d+)?', p.name)]
android_jar = max(platforms, key=lambda p: tuple(map(int, p.name.removeprefix('android-').split('.'))))/'android.jar'
source = ROOT/'test-fixtures/android-log-emitter'
output = ROOT/'build/android-log-emitter'
classes, dex = output/'classes', output/'dex'
# These generated directories belong to this task; discard stale package classes.
for directory in (classes, dex):
    if directory.exists():
        shutil.rmtree(directory)
    directory.mkdir(parents=True)

def run(command):
    subprocess.run([str(part) for part in command], check=True)

run(['javac', '-g', '-source', '8', '-target', '8', '-Xlint:-options', '-classpath', android_jar, '-d', classes, *sorted(source.glob('*.java'))])
run([tools/'d8', '--lib', android_jar, '--min-api', '26', '--output', dex, *sorted(classes.rglob('*.class'))])
unsigned, aligned, signed = output/'unsigned.apk', output/'aligned.apk', output/'LogNekoTestFixture.apk'
run([tools/'aapt2', 'link', '-I', android_jar, '--manifest', source/'AndroidManifest.xml', '--min-sdk-version', '26', '--target-sdk-version', '35', '-o', unsigned])
with zipfile.ZipFile(unsigned, 'a') as archive:
    assert 'classes.dex' not in archive.namelist()
    archive.write(dex/'classes.dex', 'classes.dex')
run([tools/'zipalign', '-f', '4', unsigned, aligned])
keystore = output/'fixture-debug.keystore'
if not keystore.exists():
    # Standard public Android debug credentials; never use this key for distribution.
    run(['keytool', '-genkeypair', '-keystore', keystore, '-storepass', 'android', '-alias', 'androiddebugkey', '-keypass', 'android', '-dname', 'CN=LogNeko Test Fixture', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '3650'])
run([tools/'apksigner', 'sign', '--ks', keystore, '--ks-key-alias', 'androiddebugkey', '--ks-pass', 'pass:android', '--key-pass', 'pass:android', '--out', signed, aligned])
run([tools/'apksigner', 'verify', signed])
print('Built verified disposable test fixture:', signed)
