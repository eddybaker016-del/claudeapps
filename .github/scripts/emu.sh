set -x
P=com.example.dashcam
dump(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | tr '>' '\n' > u.txt; }
txt(){ dump; { set +x; } 2>/dev/null; echo "TXT $1 $(grep -oE '(text|content-desc)="[^"]+"' u.txt | sort -u | tr '\n' ' ')"; set -x; }
shot(){ adb exec-out screencap -p > out/$1.png; ffmpeg -nostdin -y -v error -i out/$1.png -vf scale=240:-1 -q:v 6 out/$1.jpg; { set +x; } 2>/dev/null; echo "IMG $1 $(base64 -w0 out/$1.jpg)"; set -x; }
tapon(){ L=$(grep -E "$1" u.txt | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tail -1 | tr '][,' '    '); set -- $L; [ -n "$4" ] && adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )) || echo "TAP MISSING"; }
state(){ echo "STATE $1 front=$(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | grep -oE '[a-z.0-9]+/[A-Za-z.0-9]+') service=$(adb shell dumpsys activity services $P | grep -c 'isForeground=true')"; }
mkdir -p out
run(){ V=$1; adb uninstall $P; adb install dashcam-$V.apk; adb shell am start -n $P/.PinActivity; sleep 5; txt $V-pin; tapon 'text="Add( automatically| to [Hh]ome screen)?"'; sleep 3; adb shell input keyevent HOME; sleep 3; txt $V-home; shot $V-a
 tapon 'content-desc="Start filming"'; sleep 4; state $V-noperm-tap; txt $V-noperm; shot $V-b
 if grep -q 'While using the app' u.txt; then tapon 'text="While using the app"'; sleep 2; dump; tapon 'text="While using the app"'; sleep 2; dump; tapon 'text="Allow"'; sleep 4; state $V-allowed; txt $V-allowed; shot $V-c
  tapon 'content-desc="Stop filming"'; sleep 2; state $V-stopped; txt $V-stopped; sleep 5; fi
 adb shell input keyevent HOME; adb shell pm grant $P android.permission.CAMERA; adb shell pm grant $P android.permission.RECORD_AUDIO; sleep 2; dump
 tapon 'content-desc="Start filming"'; sleep 5; state $V-perm-tap; txt $V-perm; shot $V-d; adb shell run-as $P ls -l files/clips; adb shell input keyevent HOME; sleep 2; dump
 tapon 'content-desc="Stop filming"'; sleep 2; state $V-stop; txt $V-stop; sleep 5; dump
 tapon 'text="Ready to film"'; sleep 4; state $V-words; dump; tapon 'text="Filming the road"'; sleep 2; state $V-words-while-filming; dump; tapon 'content-desc="Stop filming"'; sleep 2; state $V-end; adb shell run-as $P ls -l files/clips; }
run old; run new
adb shell cmd appops get $P CAMERA
adb logcat -d | grep -E -A12 'FATAL EXCEPTION|PIN '; true
