#!/usr/bin/env bash
# Run from a checkout on the Compose host, after building on the signing computer.
set -euo pipefail
cd "$(dirname "$0")/.."
code=${1:?Usage: android/publish.sh VERSION_CODE}
[[ $code =~ ^[1-9][0-9]{0,8}$ ]] || exit 2
apk="private/android-release/Rangebook-$code.apk"
test -s "$apk"
digest=$(sha256sum "$apk" | cut -d' ' -f1)
docker compose exec -T rangebook python -c '
from pathlib import Path
import hashlib,os,sys,tempfile,zipfile
folder=Path("/data/android")
folder.mkdir(mode=0o700,exist_ok=True)
code=int(sys.argv[1])
dest=folder/f"Rangebook-{code}.apk"
data=sys.stdin.buffer.read(8*1024*1024+1)
if len(data)>8*1024*1024 or hashlib.sha256(data).hexdigest()!=sys.argv[2]:
    sys.exit("Incomplete or oversized APK")
if dest.exists() and dest.read_bytes()!=data:
    sys.exit("This build number already exists. Increment versionCode.")
with tempfile.NamedTemporaryFile(dir=folder,delete=False) as out:
    out.write(data)
    file=Path(out.name)
try:
    with zipfile.ZipFile(file) as z:
        assert {"AndroidManifest.xml","classes.dex"} <= set(z.namelist())
    os.replace(file,dest)
finally:
    file.unlink(missing_ok=True)
print("Published",dest.name,sys.argv[2])
' "$code" "$digest" < "$apk"
