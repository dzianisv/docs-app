#!/usr/bin/env bash
# Upgrade-path test (v0.1.12): the flow no earlier version ever
# exercised. An old build's index — photos, a text file, an accepted
# document — must survive / be purged correctly when the new build is
# installed OVER it.
#
# Why not the v0.1.6 release APK itself: every release up to v0.1.11
# was signed with a fresh per-run CI keystore, so Android refuses to
# install ANY newer build over it (INSTALL_FAILED_UPDATE_INCOMPATIBLE)
# — step 0 below demonstrates exactly that with the real release
# asset. The purge test therefore builds the v0.1.6 TAG with the new
# stable keystore, which is also how every release from v0.1.12 on
# will be upgraded in real life.
set -x
RUN_DIR="tool/smoke-screenshots/${GITHUB_RUN_ID:-local}-upgrade-$(date +%Y%m%d%H%M%S)"
mkdir -p "$RUN_DIR"

# Gate on the emulator being fully up before anything talks to it.
for i in $(seq 1 60); do
  SDK=$(adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
  [ "$SDK" = "35" ] && break
  sleep 5
done
echo "emulator sdk=$SDK"

# ---- 0. Evidence: the shipped v0.1.6 APK cannot be upgraded over ----
gradle assembleDebug --no-daemon || exit 1
if curl -sL -o /tmp/docsapp-v016.apk \
    https://github.com/dzianisv/docs-app/releases/download/v0.1.6/app-release.apk \
    && [ -s /tmp/docsapp-v016.apk ]; then
  adb install /tmp/docsapp-v016.apk 2>&1 | tee "$RUN_DIR/signature-check.txt" || true
  adb install -r app/build/outputs/apk/debug/app-debug.apk 2>&1 \
    | tee -a "$RUN_DIR/signature-check.txt" || true
  adb uninstall com.dzianisv.docsapp || true
fi

# ---- 1. Old build (v0.1.6) with the stable key; seed its index ----
git worktree add /tmp/old-app v0.1.6 || exit 1
cp docsapp.keystore /tmp/old-app/debug.keystore
cp tool/UpgradeSeedTest.kt \
  /tmp/old-app/app/src/androidTest/java/com/dzianisv/docsapp/UpgradeSeedTest.kt
(cd /tmp/old-app && gradle installDebug installDebugAndroidTest --no-daemon) || exit 1
adb shell am instrument -w -e class com.dzianisv.docsapp.UpgradeSeedTest \
  com.dzianisv.docsapp.test/androidx.test.runner.AndroidJUnitRunner \
  | tee /tmp/seed-result.txt
grep -q "OK (1 test)" /tmp/seed-result.txt || exit 1
adb uninstall com.dzianisv.docsapp.test || true

# ---- 2. Drive the old app's UI: accept the PDF, leave photo pending ----
python3 tool/upgrade_drive.py || exit 1

# ---- 3. Install the NEW build over the old one (same signature) ----
gradle installDebug installDebugAndroidTest --no-daemon || exit 1

# ---- 4. Assert the post-upgrade state inside the new app ----
adb shell am instrument -w \
  -e class com.dzianisv.docsapp.UpgradePurgeTest -e upgradeSeeded true \
  com.dzianisv.docsapp.test/androidx.test.runner.AndroidJUnitRunner \
  | tee /tmp/upgrade-result.txt
grep -q "OK (1 test)" /tmp/upgrade-result.txt
STATUS=$?
adb pull /sdcard/Pictures/DocsAppSmoke "$RUN_DIR/" || true
ls -la "$RUN_DIR" || true
exit $STATUS
