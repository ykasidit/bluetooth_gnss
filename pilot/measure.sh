#!/bin/sh
# Pilot measurements on a phone over adb (run by the owner; see ../docs/pilot_spec.md "Measurement").
#   ./measure.sh          install, cold start x5 (pilot and the Flutter app if installed), memory, frames, report
#   ./measure.sh soak     24 h: every 10 min HOME then reopen the pilot (screen must stay on), then the report
# Output: one table on stdout; files in ./measure_out/.
# Run it twice, TalkBack off and on (A10): the report's talkback field tells the runs apart.
set -e
cd "$(dirname "$0")"
PILOT=com.clearevo.btgnss_pilot
FLUTTER=com.clearevo.bluetooth_gnss
OUT=measure_out
mkdir -p "$OUT"
adb get-state >/dev/null || { echo "no device: connect it and allow USB debugging" >&2; exit 1; }

cold() { # package activity -> ms of 5 cold starts
	for i in 1 2 3 4 5; do
		adb shell am force-stop "$1"
		sleep 2
		adb shell am start -W -n "$1/$2" | awk '/TotalTime/ {print $2}'
	done | tr '\n' ' '
}

pss() { # package or pid -> TOTAL PSS in MB
	adb shell dumpsys meminfo "$1" | awk '/TOTAL PSS:/ {printf "%.1f", $3/1024; exit} /^ *TOTAL / {printf "%.1f", $2/1024; exit}'
}

# The WebView renderer is its own sandboxed process (A5), not in the app's PSS. Android names no owner for it,
# so the pilot's is taken as the sandboxed process that appeared when the pilot started (newest PID); close other
# WebView apps first. Prints its PSS in MB, or "?" when none is found.
renderers() {
	adb shell ps -A -o PID,NAME | awk '/sandboxed_process/ {print $1}' | sort -n | tr '\n' ' '
}
renderer_pss() { # $1 = renderer PIDs seen before the pilot started
	pid=$(for p in $(renderers); do case " $1 " in *" $p "*) ;; *) echo "$p" ;; esac; done | tail -1)
	if [ -n "$pid" ]; then pss "$pid"; else echo "?"; fi
}

num() { # key file -> the first number after "key": in the report, or "?"
	v=$(grep -o "\"$1\": *[0-9.]*" "$2" 2>/dev/null | head -1 | sed 's/.*: *//')
	echo "${v:-?}"
}

# What the report says that the am start / dumpsys numbers cannot (R1-M1..M3).
summary() { # report file
	[ -s "$1" ] || { echo "report: not pulled"; return; }
	st=$(num starts "$1")
	echo "report: first state $(num cold_start_ms "$1") ms after process start (cold_start_ms) | blanks_java $(num blanks_java "$1") | renderer gone $(num renderer_gone "$1") | page blanks $(num blanks "$1") | ctx lost $(num ctx_lost "$1") rebuilt $(num ctx_rebuilt "$1") | starts $st"
	case "$st" in
	''|'?'|0|1) ;;
	*) echo "NOTE: starts $st - Android killed and restarted the pilot $((st - 1)) times: those cycles measured cold restarts, not resumes" ;;
	esac
}

if [ "$1" = soak ]; then
	n=${SOAK_CYCLES:-144}
	adb shell am force-stop "$PILOT"
	before=$(renderers)
	adb shell am start -n "$PILOT/.pilot_activity" >/dev/null
	sleep 5
	i=0
	while [ "$i" -lt "$n" ]; do
		sleep 600
		# the report first: Android may kill the pilot while it is in the background (A9)
		adb exec-out run-as "$PILOT" cat files/pilot_report.json > "$OUT/pilot_report_$i.json" || true
		echo "cycle $i/$n app $(pss $PILOT) MB renderer $(renderer_pss "$before") MB | blanks_java $(num blanks_java "$OUT/pilot_report_$i.json") renderer gone $(num renderer_gone "$OUT/pilot_report_$i.json") starts $(num starts "$OUT/pilot_report_$i.json")"
		adb shell input keyevent KEYCODE_HOME
		sleep 5
		adb shell am start -n "$PILOT/.pilot_activity" >/dev/null
		i=$((i + 1))
	done
else
	adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
	echo "pilot cold start ms: $(cold $PILOT .pilot_activity)" | tee "$OUT/cold.txt"
	if adb shell pm path "$FLUTTER" >/dev/null 2>&1; then
		echo "flutter cold start ms: $(cold $FLUTTER .MainActivity)" | tee -a "$OUT/cold.txt"
	fi
	adb shell am force-stop "$PILOT"
	before=$(renderers)
	adb shell am start -n "$PILOT/.pilot_activity" >/dev/null
	sleep 60
	adb shell dumpsys gfxinfo "$PILOT" > "$OUT/gfxinfo.txt"
	echo "pilot PSS after 60 s: app $(pss $PILOT) MB + WebView renderer $(renderer_pss "$before") MB" | tee "$OUT/mem.txt"
	if adb shell pm path "$FLUTTER" >/dev/null 2>&1; then
		adb shell am start -n "$FLUTTER/.MainActivity" >/dev/null
		# an idle Flutter screen is no comparison (A7): the same 10 Hz stream must be running
		printf "In the Bluetooth GNSS app, connect the DEMO source on pilot/build/demo_10hz_600s.nmea, then press Enter: "
		read -r _
		sleep 60
		echo "flutter PSS after 60 s: $(pss $FLUTTER) MB (one process; compare only with its DEMO on pilot/build/demo_10hz_600s.nmea: A7)" | tee -a "$OUT/mem.txt"
	fi
	grep -E "Total frames rendered|Janky frames|50th|90th|95th|99th" "$OUT/gfxinfo.txt" || true
fi
adb exec-out run-as "$PILOT" cat files/pilot_report.json > "$OUT/pilot_report.json" && echo "report: $OUT/pilot_report.json"
summary "$OUT/pilot_report.json"
