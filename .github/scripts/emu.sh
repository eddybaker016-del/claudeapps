set -x
P=com.example.roadtrace
dump(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | tr '>' '\n' > u.txt; }
txt(){ dump; { set +x; } 2>/dev/null; echo "TXT $1 $(grep -oE '(text|content-desc)="[^"]+"' u.txt | sort -u | tr '\n' ' ')"; set -x; }
shot(){ adb exec-out screencap -p > out/$1.png; ffmpeg -nostdin -y -v error -i out/$1.png -vf scale=360:-1 -q:v 6 out/$1.jpg; { set +x; } 2>/dev/null; echo "IMG $1 $(base64 -w0 out/$1.jpg)"; set -x; }
tapon(){ L=$(grep -E "$1" u.txt | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tail -1 | tr '][,' '    '); set -- $L; [ -n "$4" ] && adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )) || echo "TAP MISSING"; }
state(){ { set +x; } 2>/dev/null; echo "STATE $1 service=$(adb shell dumpsys activity services $P | grep -c 'isForeground=true') alarm=$(adb shell dumpsys alarm | grep -A6 "$P/.Watchdog\|$P.*Watchdog" | grep -oE 'origWhen=[^w]*|whenElapsed=[^ ]*' | sort -u | tr '\n' ' ')"; set -x; }
menu(){ dump; tapon 'content-desc="Menu"'; sleep 2; txt $1; shot $1; }
ring(){ adb shell am broadcast -n $P/.Watchdog; sleep 4; }
mkdir -p out
adb root; sleep 3; adb wait-for-device
adb install rt.apk
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $P android.permission.$p; done
adb shell dumpsys deviceidle whitelist +$P
adb shell am start -n $P/.MainActivity; sleep 8; adb shell date; state on; menu menu-on
adb shell input keyevent BACK; adb shell input keyevent HOME; sleep 1
adb shell cmd connectivity airplane-mode enable
adb shell am stopservice -n $P/.RecordService; sleep 3; state killed
ring; state after-alarm-offline
adb shell am start -n $P/.MainActivity; sleep 3; menu m2; tapon 'text="Pause recording"'; sleep 2; dump; tapon 'text="1 hour"'; sleep 3; state paused-1h; menu menu-paused
adb shell input keyevent BACK; ring; state paused-1h-after-ring
menu m3; tapon 'text="Resume recording"'; sleep 3; state resumed
menu m4; tapon 'text="Pause recording"'; sleep 2; dump; tapon 'text="Until I turn it back on"'; sleep 3; state paused-forever; ring; state paused-forever-after-ring
adb shell dumpsys alarm | grep -m5 -B1 -A5 Watchdog
adb logcat -d | grep -E -A12 'FATAL EXCEPTION'; true
