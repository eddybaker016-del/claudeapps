P=com.example.news
dump(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | tr '>' '\n' > u.txt; }
shot(){ dump; echo "TXT $1 :: $(grep -oE '(text|content-desc)="[^"]+"' u.txt | sed -E 's/^(text|content-desc)=//' | uniq | tr '\n' ' ' | cut -c1-1500)"; adb exec-out screencap -p > s.png; ffmpeg -nostdin -y -v error -i s.png -vf scale=400:-1 -q:v 5 s.jpg; echo "IMG $1 $(base64 -w0 s.jpg)"; }
tapon(){ dump; L=$(grep -E "$1" u.txt | ${2:-head} -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '    '); set -- $L; [ -n "$4" ] && adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )) || echo "TAP MISSING"; sleep 1.5; }
adb root >/dev/null; sleep 3; adb wait-for-device; adb shell settings put global window_animation_scale 0
adb install news/build/outputs/apk/debug/news-debug.apk
curl -s https://www.france24.com/en/rss | tr '\n' ' ' | sed 's/<item>/\n<item>/g' | grep -m2 -i 'presidential election has' | cut -c1-1500; echo
adb shell am start -W -n $P/.MainActivity | grep Time; sleep 9
tapon 'text="USA"' tail; sleep 7; tapon 'text="Feeds"'; tapon 'class="android.view.View".*checkable="true"'; shot 01-nbc-off; adb shell input keyevent BACK; sleep 2; shot 02-usa; adb shell cat /data/data/$P/files/settings.json | cut -c1-300; echo
adb shell input swipe 500 1700 500 500 200; sleep 2; shot 03-scrolled
tapon 'text="Canada' tail; sleep 7; adb shell input swipe 500 700 500 1700 300; sleep 0.5; shot 04-canada
tapon 'text="Global"' tail; sleep 8; shot 05-global; adb shell input swipe 500 1700 500 700 200; sleep 2; shot 06-global-down
adb logcat -d | grep -E -A14 'FATAL EXCEPTION|ANR in com.example.news' | head -60; true
