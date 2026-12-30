#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
out=$(mktemp -d)
trap 'python3 -c "import shutil,sys; shutil.rmtree(sys.argv[1])" "$out"' EXIT
javac --release 11 -d "$out" android/src/com/rangebook/camera/{SwingBuffer,ReplayMath,DriveConfig,CoachPhysics,TrainingMath,LandingScale,AutoReplay,CaptureMath,ClubSpeedMath}.java \
    tests/SwingBufferTest.java tests/android/{ReviewTest,TrainingTest}.java
java -ea -Xmx192m -cp "$out" com.rangebook.camera.SwingBufferTest
java -ea -Xmx192m -cp "$out" com.rangebook.camera.ReviewTest
java -ea -Xmx192m -cp "$out" com.rangebook.camera.TrainingTest
