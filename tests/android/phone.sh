#!/usr/bin/env bash
# Test a distinct QA package on a throwaway emulator. Never signs with production credentials.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ ${ANDROID_SERIAL:-} == emulator-* && $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
export ANDROID_HOME=${ANDROID_HOME:-$PWD/private/android/sdk}
out=$(mktemp -d "$PWD/private/phone-test.XXXXXXXX")
trap 'python3 -c "import sys,shutil;shutil.rmtree(sys.argv[1])" "$out"' EXIT
cp -r android "$out/"
cp tests/android/{PhoneTest,LocalTrainingTest,TestPlan,UpdateTest}.java "$out/android/src/com/rangebook/camera/"
cd "$out"
sed -i 's/package="com.rangebook.camera"/package="com.rangebook.phoneqa"/;s/android:name=".MainActivity"/android:name="com.rangebook.camera.MainActivity"/;s|</manifest>|<instrumentation android:name="com.rangebook.camera.PhoneTest" android:targetPackage="com.rangebook.phoneqa"/></manifest>|' android/AndroidManifest.xml
sed -i 's/link -I/link --custom-package com.rangebook.camera -I/' android/build.sh
mkdir -p android/res/raw
ffmpeg -v error -f lavfi -i 'testsrc=size=180x320:rate=120:duration=2' -pix_fmt yuv420p -c:v libx264 -threads 2 -g 20 android/res/raw/fixture.mp4
android/build.sh --init-key
android/build.sh
adb install private/android-release/Rangebook-*.apk
trap 'adb uninstall com.rangebook.phoneqa; python3 -c "import sys,shutil;shutil.rmtree(sys.argv[1])" "$out"' EXIT
adb shell am instrument -w com.rangebook.phoneqa/com.rangebook.camera.PhoneTest | tee results
grep -q PHONE_TESTS_PASSED results
