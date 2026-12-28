"""Check a public Android build locally and again before publishing it on GitHub."""
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

# Public SHA-256 fingerprint of the APK certificate. Never upload the key or password.
SIGNER = "a5d65561fe749f31658920d2cf7c54bd5084636c42e8e1e56b76a7443664c625"
HOSTS = {b"auth.openai.com", b"api.openai.com", b"chatgpt.com",
         b"generativelanguage.googleapis.com", b"aistudio.google.com",
         b"accounts.google.com", b"oauth2.googleapis.com", b"www.googleapis.com",
         b"127.0.0.1", b"github.com", b"api.github.com", b"schemas.android.com"}


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def verify(apk, tools):
    manifest = ET.parse("android/AndroidManifest.xml").getroot()
    package = manifest.attrib["package"]
    code = manifest.attrib["{http://schemas.android.com/apk/res/android}versionCode"]
    version = manifest.attrib["{http://schemas.android.com/apk/res/android}versionName"]
    require(package == "com.rangebook.camera" and re.fullmatch(r"[1-9][0-9]{0,8}", code)
            and re.fullmatch(r"[0-9]{1,4}\.[0-9]{1,4}(?:\.[0-9]{1,4})?", version),
            "Invalid release version or package.")
    require(0 < apk.stat().st_size <= 8 * 1024 * 1024, "Invalid APK size.")
    signer = subprocess.check_output([tools / "apksigner", "verify", "--print-certs", apk], text=True)
    require(re.findall(r"certificate SHA-256 digest: ([0-9a-f]+)", signer) == [SIGNER],
            "Use the original Rangebook release key.")
    meta = subprocess.check_output([tools / "aapt", "dump", "badging", apk], text=True)
    require(meta.startswith(f"package: name='{package}' versionCode='{code}' versionName='{version}' "),
            "APK and source manifest do not match.")
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.infolist():
            require(re.fullmatch(r"AndroidManifest.xml|classes[0-9]*\.dex|resources\.arsc|"
                                 r"res/drawable/(?:flag|ic_nav_[a-z]+)\.xml|META-INF/(?:MANIFEST.MF|RANGEBOO\.(?:RSA|SF))", entry.filename),
                    "Unexpected APK content. Inspect the archive before publishing.")
            data = archive.read(entry)
            if not entry.filename.endswith(".dex"):
                data = data.replace(b"\0", b"")
            hosts = set(re.findall(rb"https?://([a-zA-Z0-9_.-]+)", data))
            require(not hosts - HOSTS, "Unexpected embedded hostname. Rebuild without RANGEBOOK_URL.")
    print(f"Validated APK SHA-256 {hashlib.sha256(apk.read_bytes()).hexdigest()}", file=sys.stderr)
    return f"android-v{version}-b{code}"


if __name__ == "__main__":
    sdk = Path(os.environ.get("ANDROID_HOME", "private/android/sdk"))
    tools = sdk / "build-tools/36.0.0"
    if not tools.exists():
        tools = sdk / "android-16"
    print(verify(Path(sys.argv[1]), Path(os.environ.get("BUILD_TOOLS", tools))))
