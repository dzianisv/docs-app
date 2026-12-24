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
# Screenshots: the test exports them to Pictures/DocsAppSmoke via
# MediaStore (app-private and Android/data dirs are not shell-readable
# on API 35). Public Pictures is adb-pullable.
adb pull /sdcard/Pictures/DocsAppSmoke "$RUN_DIR/" || true
ls -la "$RUN_DIR" || true
exit $STATUS
