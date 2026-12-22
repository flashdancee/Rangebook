#!/usr/bin/env bash
# No Gradle, third-party runtime, downloaded signing material or cloud build.
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
root=$PWD/private
sdk=${ANDROID_HOME:-$root/android/sdk}
tools=${BUILD_TOOLS:-$sdk/build-tools/36.0.0}
jar=$sdk/platforms/android-36/android.jar
if [[ ! -e $jar ]]; then jar=$sdk/android-36/android.jar; fi
if [[ ! -d $tools ]]; then tools=$sdk/android-16; fi
test -f "$jar" && test -x "$tools/aapt2" || { echo "Install Android SDK 36 and build tools 36.0.0"; exit 1; }
keys=$root/android-signing
release=$root/android-release
mkdir -p "$root" "$release"
if [[ ${1:-} == --init-key ]]; then
    mkdir "$keys" # fail closed if already initialized
    python3 -c 'import secrets; print(secrets.token_hex(32))' > "$keys/password.secret"
    keytool -genkeypair -storetype PKCS12 -keystore "$keys/rangebook.p12" -alias rangebook \
        -keyalg RSA -keysize 3072 -dname 'CN=Rangebook' -validity 15000 -storepass:file "$keys/password.secret"
    echo 'Back up the entire private/android-signing directory securely.'
    exit 0
fi
test -s "$keys/rangebook.p12" || { echo "Restore the signing directory or initialize once with --init-key."; exit 1; }
out=$(mktemp -d "$root/android-build.XXXXXXXX")
trap 'python3 -c "import shutil,sys; shutil.rmtree(sys.argv[1])" "$out"' EXIT
mkdir -p "$out"/{generated,classes,dex}
code=$(python3 - "$out" <<'PY'
import json, os, re, sys, xml.etree.ElementTree as ET
from pathlib import Path
host=os.environ.get('RANGEBOOK_URL','').rstrip('/')
if host and not re.fullmatch(r'https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?',host):
    sys.exit('Expected an HTTPS origin')
manifest=ET.parse('android/AndroidManifest.xml').getroot()
code=int(manifest.get('{http://schemas.android.com/apk/res/android}versionCode'))
name=manifest.get('{http://schemas.android.com/apk/res/android}versionName')
assert 0 < code < 1_000_000_000
(Path(sys.argv[1])/'generated'/'Defaults.java').write_text(
    'package com.rangebook.camera; final class Defaults { static final String URL='+json.dumps(host)+
    '; static final String VERSION='+json.dumps(name)+'; static final int BUILD='+str(code)+'; }')
print(code)
PY
)
"$tools/aapt2" compile --dir android/res -o "$out/resources.zip"
"$tools/aapt2" link -I "$jar" --manifest android/AndroidManifest.xml --java "$out/generated" -o "$out/base.apk" "$out/resources.zip"
javac --release 11 -encoding UTF-8 -cp "$jar" -d "$out/classes" android/src/com/rangebook/camera/*.java "$out/generated/Defaults.java" "$out/generated/com/rangebook/camera/R.java"
(cd "$out/classes"; jar cf "$out/input.jar" .)
"$tools/d8" --min-api 31 --lib "$jar" --output "$out/dex" "$out/input.jar"
python3 - "$out" <<'PY'
from pathlib import Path
import sys,zipfile
out=Path(sys.argv[1])
with zipfile.ZipFile(out/'base.apk','a',zipfile.ZIP_DEFLATED) as apk:
    for dex in (out/'dex').glob('*.dex'):
        apk.write(dex,dex.name)
PY
"$tools/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
"$tools/apksigner" sign --ks "$keys/rangebook.p12" --ks-pass "file:$keys/password.secret" --out "$out/signed.apk" "$out/aligned.apk"
"$tools/apksigner" verify --verbose "$out/signed.apk"
mv "$out/signed.apk" "$release/Rangebook-$code.apk"
sha256sum "$release/Rangebook-$code.apk"
