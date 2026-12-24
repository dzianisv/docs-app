#!/usr/bin/env bash
# Emulator smoke test: run the instrumented Compose suite, then pull the
# screenshots the test saved into a run-stamped dir for CI upload.
set -x
RUN_DIR="tool/smoke-screenshots/${GITHUB_RUN_ID:-local}-$(date +%Y%m%d%H%M%S)"
mkdir -p "$RUN_DIR"
# Gate on the emulator being fully up before Gradle talks to it.
for i in $(seq 1 60); do
  SDK=$(adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
  [ "$SDK" = "35" ] && break
  sleep 5
done
echo "emulator sdk=$SDK"
gradle installDebug --no-daemon
adb shell pm grant com.dzianisv.docsapp android.permission.READ_MEDIA_IMAGES || true
gradle connectedDebugAndroidTest --no-daemon
STATUS=$?
# Android 11+ blocks shell access to Android/data; the test saves
# screenshots to the app-internal dir, pulled via run-as (debug build).
for f in 01-launch.png 02-inbox-proposal.png 03-explorer.png 04-done.png 05-signature-pad.png 06-sign-screen.png 07-signed-in-explorer.png; do
  adb exec-out run-as com.dzianisv.docsapp cat "files/smoke-screenshots/$f" > "$RUN_DIR/$f" 2>/dev/null || true
done
ls -la "$RUN_DIR" || true
exit $STATUS
