#!/usr/bin/env bash
# Build only. Never provision, clear data, or change affinity on the connected device.
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
cd "$src/../../.gradle/android-test"
api=../../build/api/mindustry-160.9.jar
mkdir -p affinity/classes affinity/dex
javac --release 17 -cp "$api:android.jar" -d affinity/classes "$src/AffinityProbe.java"
sdk/android-15/d8 --min-api 26 --lib android.jar --classpath "$api" --output affinity/dex \
    affinity/classes/tms/test/AffinityProbe.class
cat >affinity/dex/mod.hjson <<'META'
name: tms-affinity-test
java: true
hidden: true
minGameVersion: 160.9
main: tms.test.AffinityProbe
META
jar cf affinity.jar -C affinity/dex .
