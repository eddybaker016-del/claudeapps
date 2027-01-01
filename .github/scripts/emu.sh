P=com.example.news
dump(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | tr '>' '\n' > u.txt; }
shot(){ dump; echo "TXT $1 :: $(grep -oE '(text|content-desc)="[^"]+"' u.txt | sed -E 's/^(text|content-desc)=//' | uniq | tr '\n' ' ' | cut -c1-1500)"; adb exec-out screencap -p > s.png; ffmpeg -nostdin -y -v error -i s.png -vf scale=400:-1 -q:v 5 s.jpg; echo "IMG $1 $(base64 -w0 s.jpg)"; }
tapon(){ dump; L=$(grep -E "$1" u.txt | ${2:-head} -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '    '); set -- $L; [ -n "$4" ] && adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )) || echo "TAP MISSING"; sleep 1.5; }
adb root >/dev/null; sleep 3; adb wait-for-device; adb shell settings put global window_animation_scale 0
adb install news/build/outputs/apk/debug/news-debug.apk
adb shell am start -W -n $P/.MainActivity | grep Time; sleep 9
tapon 'text="USA"' tail; sleep 8; tapon 'text="Feeds"'; dump; grep 'checkable="true"' u.txt | cut -c1-300 | head -3; tapon 'checkable="true"'; shot 01-nbc-off; adb shell input keyevent BACK; sleep 2; shot 02-usa
tapon 'text="Feeds"'; adb shell input swipe 500 1700 500 500 200; sleep 1; tapon 'class="android.widget.EditText"'; adb shell input text www.theverge.com; adb shell input keyevent ENTER; sleep 6; adb shell input keyevent BACK; sleep 1; shot 03-added
adb shell cat /data/data/$P/files/settings.json | cut -c1-600; echo
adb shell am force-stop $P; adb shell svc wifi disable; adb shell svc data disable; sleep 2; adb shell am start -n $P/.MainActivity >/dev/null; sleep 4; shot 04-restart
adb shell input swipe 500 700 500 1700 300; sleep 5; shot 05-no-internet; tapon 'text="Global"' tail; sleep 3; shot 06-never-loaded
adb shell svc wifi enable; adb shell svc data enable; sleep 8; adb shell settings put system font_scale 1.3; sleep 3; adb shell input swipe 500 700 500 1700 300; sleep 9; shot 07-big-text
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; shot 08-sideways
adb logcat -d | grep -E -A14 'FATAL EXCEPTION|ANR in com.example.news' | head -60; true
