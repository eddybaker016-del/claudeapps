set -x
P=com.example.dashcam
state(){ { set +x; } 2>/dev/null; echo "STATE $1 pid=$(adb shell pidof $P) foreground=$(adb shell dumpsys activity services $P | grep -c 'isForeground=true') records=$(adb shell dumpsys activity services $P | grep -c 'ServiceRecord{') notif=$(adb shell dumpsys notification --noredact | grep -A60 "pkg=$P" | grep -oE 'android.(title|text)=String \([^)]*\)' | sort -u | tr '\n' ' ') clips=$(adb shell ls /data/data/$P/files/clips | tr '\n' ' ')"; set -x; }
adb root; sleep 3; adb wait-for-device
adb install -r dashcam/build/outputs/apk/debug/dashcam-debug.apk
for p in CAMERA RECORD_AUDIO POST_NOTIFICATIONS; do adb shell pm grant $P android.permission.$p; done
adb shell am start -n $P/.MainActivity; sleep 8; state opened
adb shell am start-foreground-service -n $P/.RecorderService -a start; sleep 12; state filming
adb shell input keyevent HOME; sleep 2
adb shell kill -9 $(adb shell pidof $P); sleep 20; state after-kill
adb shell am start -n $P/.MainActivity; sleep 6
adb shell am start-foreground-service -n $P/.RecorderService -a start; sleep 8; state filming-again
adb shell am start-service -n $P/.RecorderService -a stop; sleep 5; state stopped
adb logcat -d | grep -E "FATAL EXCEPTION|RecorderService|ANR in" -A8 | grep -iE "dashcam|FATAL|ANR|restart" | tail -30; true
