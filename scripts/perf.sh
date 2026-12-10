#!/usr/bin/env bash
# Emulator benchmark: v0.9.1 (main's debug APK, what phones run today) against this branch's
# release APK, on the same seeded SMS database. Run by .github/workflows/perf.yml.
# Usage: scripts/perf.sh <base-debug.apk> <new-debug.apk> <new-release.apk>
set -uo pipefail
BASE=$1; NEW_DEBUG=$2; NEW_RELEASE=$3
# Each APK's own application id: main's builds are app.sandesh, Play builds io.github.veluribharath.sandesh.
# Classes stay in the app.sandesh package either way, so components are named in full below.
AAPT=$(ls "${ANDROID_HOME:-$ANDROID_SDK_ROOT}"/build-tools/*/aapt2 | tail -1)
pkg_of() { "$AAPT" dump badging "$1" | sed -n "s/^package: name='\([^']*\)'.*/\1/p"; }
PKG=$(pkg_of "$NEW_DEBUG")
OUT=${GITHUB_STEP_SUMMARY:-/dev/stdout}
LAUNCHES=10

make_default() {
  adb shell cmd role add-role-holder android.app.role.SMS $PKG 0 || adb shell cmd role add-role-holder android.app.role.SMS $PKG
  adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
  adb shell cmd role get-role-holders android.app.role.SMS
}

wait_log() { # wait_log <pattern> <seconds>
  for _ in $(seq 1 "$2"); do
    line=$(adb logcat -d -s SandeshPerf:I | grep -m1 "$1") && { echo "$line"; return 0; }
    sleep 1
  done
  return 1
}

cold_starts() { # prints the median TotalTime of $LAUNCHES cold launches
  local times=()
  for _ in $(seq 1 $LAUNCHES); do
    adb shell am force-stop $PKG; sleep 1
    t=$(adb shell am start -W -n $PKG/app.sandesh.MainActivity | grep -m1 TotalTime | tr -dc '0-9')
    times+=("$t"); sleep 3
  done
  printf '%s\n' "${times[@]}" | sort -n | awk '{a[NR]=$1} END {print a[int((NR+1)/2)]}'
}

measure() { # measure <label> <apk>
  adb uninstall $PKG >/dev/null 2>&1
  PKG=$(pkg_of "$2")
  adb uninstall $PKG >/dev/null 2>&1
  adb install -r "$2" >/dev/null
  make_default
  # First launch: Android installs the baseline profile (release); then compile as a phone does when idle.
  adb shell am start -W -n $PKG/app.sandesh.MainActivity >/dev/null; sleep 8
  adb shell cmd package compile -f -m speed-profile $PKG >/dev/null 2>&1 || true
  local start
  start=$(cold_starts)
  local size=$(stat -c %s "$2")
  echo "| $1 | $((size / 1024)) KB | ${start} ms |" >> "$OUT"
  echo "::notice title=perf $1::APK $((size / 1024)) KB, cold start ${start} ms"
}

adb logcat -c
# Seed the SMS database once with the debug build of this branch (it has the seeding hook).
adb install -r "$NEW_DEBUG" >/dev/null
make_default
adb shell am start -W -n $PKG/app.sandesh.MainActivity >/dev/null; sleep 3 # keep the process in the foreground
adb shell am broadcast -a app.sandesh.perf.SEED -n $PKG/app.sandesh.perf.PerfReceiver --ei messages 6000
seeded=$(wait_log "seeded" 1200) || echo "::warning::seeding did not finish"
echo "$seeded"
adb shell am broadcast -a app.sandesh.perf.BENCH -n $PKG/app.sandesh.perf.PerfReceiver --ei runs 7
bench=$(wait_log "BENCH" 300) || echo "::warning::inbox benchmark did not finish"
echo "::notice title=perf inbox read::${bench#*SandeshPerf: }"

{
  echo "## Sandesh speed: v0.9.1 vs this branch (emulator, 6,000 SMS)"
  echo
  echo "Inbox read (same process, same data): ${bench#*SandeshPerf: }"
  echo
  echo "| Build | APK | Cold start (median of $LAUNCHES) |"
  echo "|---|---|---|"
} >> "$OUT"
measure "v0.9.1 (main, debug)" "$BASE"
measure "This branch (release)" "$NEW_RELEASE"
measure "This branch (debug)" "$NEW_DEBUG"
