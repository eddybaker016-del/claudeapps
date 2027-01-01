P=com.example.news
dump(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | tr '>' '\n' > u.txt; }
shot(){ dump; echo "TXT $1 :: $(grep -oE '(text|content-desc)="[^"]+"' u.txt | sed -E 's/^(text|content-desc)=//' | uniq | tr '\n' ' ' | cut -c1-1500)"; adb exec-out screencap -p > s.png; ffmpeg -nostdin -y -v error -i s.png -vf scale=400:-1 -q:v 5 s.jpg; echo "IMG $1 $(base64 -w0 s.jpg)"; }
tapon(){ dump; L=$(grep -E "$1" u.txt | ${2:-head} -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '    '); set -- $L; [ -n "$4" ] && adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )) || echo "TAP MISSING"; sleep 1.5; }
adb root >/dev/null; sleep 3; adb wait-for-device; adb shell settings put global window_animation_scale 0
adb install news/build/outputs/apk/debug/news-debug.apk
adb shell am start -W -n $P/.MainActivity | grep Time; sleep 12; shot 01-economy
tapon 'text="Canada' tail; sleep 9; shot 02-canada; adb shell input swipe 500 1800 500 700 300; sleep 3; shot 03-canada-down
adb shell input swipe 900 1500 150 1500 200; sleep 9; shot 04-swiped-usa
tapon 'text="Fox News"'; shot 05-only-fox
tapon 'content-desc="Save story"'; tapon 'text="Saved"'; shot 06-saved
tapon 'text="Global"' tail; sleep 9; shot 07-global
tapon 'text="Feeds"'; shot 08-feeds
tapon 'text="USA"' tail; shot 09-feeds-usa; tapon 'checkable="true"'; adb shell input keyevent BACK; sleep 2; shot 10-usa-nbc-off
tapon 'text="Feeds"'; adb shell input swipe 500 1700 500 500 200; sleep 1; tapon 'class="android.widget.EditText"'; adb shell input text www.theverge.com; adb shell input keyevent ENTER; sleep 6; shot 11-added
adb shell input keyevent BACK; sleep 1; adb shell am force-stop $P; adb shell svc wifi disable; adb shell svc data disable; sleep 2; adb shell "cmd uimode night yes" ; adb shell am start -n $P/.MainActivity >/dev/null; sleep 4; shot 12-dark-offline
tapon 'text="Economy"' tail; sleep 2; shot 13-dark-economy
adb shell svc wifi enable; adb shell svc data enable; sleep 8; adb shell input swipe 500 700 500 1700 300; sleep 8; shot 14-pulled
tapon 'text="Global"' tail; sleep 3; adb shell input tap 500 700; sleep 8; shot 15-story; adb shell input keyevent BACK; sleep 2
adb logcat -d | grep -E -A14 'FATAL EXCEPTION|ANR in com.example.news' | head -60; adb shell "du -s /data/data/$P/files /data/data/$P/cache"; true
