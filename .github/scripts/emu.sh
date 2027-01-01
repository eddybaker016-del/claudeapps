P=com.example.cleaner; D=com.example.dashcam; S=/sdcard; mkdir -p out
dump(){ adb shell uiautomator dump /sdcard/Android/u.xml >/dev/null 2>&1; adb shell cat /sdcard/Android/u.xml | tr '>' '\n' > u.txt; }
txt(){ dump; echo "TXT $1 :: $(grep -oE '(text|content-desc)="[^"]+"' u.txt | sed -E 's/^(text|content-desc)=//' | uniq | tr '\n' ' ')"; }
shot(){ txt $1; adb exec-out screencap -p > s.png; ffmpeg -nostdin -y -v error -i s.png -vf scale=360:-1 -q:v 5 s.jpg; echo "IMG $1 $(base64 -w0 s.jpg)"; }
tapon(){ dump; L=$(grep -E "$1" u.txt | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '    '); set -- "$1" $L; [ -n "$5" ] && adb shell input tap $(( ($2+$4)/2 )) $(( ($3+$5)/2 )) || echo "TAP MISSING $1"; sleep 2; }
back(){ adb shell input keyevent BACK; sleep 1; }
files(){ echo "FILES $1 :: $(adb shell "cd $S; find DCIM Pictures Download OldGame Documents .CleanerTrash -type f 2>/dev/null" | sort | tr '\n' ' ')"; }
cachesize(){ echo "CACHE $1 :: $(adb shell "du -sk /data/data/$D/cache /data/data/org.mozilla.firefox/cache" 2>/dev/null | tr '\n' ' ')"; }
mkcache(){ U=$(adb shell stat -c %u /data/data/$1 | tr -d '\r'); adb shell "mkdir -p /data/data/$1/cache; dd if=/dev/urandom of=/data/data/$1/cache/x bs=1M count=$2; chown -R $U:$((U+10000)) /data/data/$1/cache; restorecon -R /data/data/$1" 2>/dev/null; }
pic(){ adb exec-out screencap -p > s.png; ffmpeg -nostdin -y -v error -i s.png -vf scale=360:-1 -q:v 5 s.jpg; echo "IMG $1 $(base64 -w0 s.jpg)"; }
fresh(){ adb shell am force-stop $P; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep ${1:-8}; }
down(){ adb shell input swipe 500 1700 500 500 300; sleep 1; }
files(){ echo "FILES $1 :: $(adb shell "cd $S; find DCIM Pictures Download OldGame Documents .CleanerTrash Android/media -type f 2>/dev/null; ls -d Pictures/*" | grep -v thumbnails | sed 's/Trash\/[0-9a-f-]*/T/' | sort | tr '\n' ' ')"; }
adb root; sleep 4; adb wait-for-device; adb shell settings put global window_animation_scale 0
adb install cleaner/build/outputs/apk/debug/cleaner-debug.apk; adb install dashcam/build/outputs/apk/debug/dashcam-debug.apk; adb install firefox.apk
W=$S/Android/media/com.whatsapp/WhatsApp
adb shell mkdir -p $S/DCIM/Camera $S/DCIM/Screenshots $S/Pictures/Emptied $S/Download $S/OldGame/data $S/Documents $W/Media $W/Databases
adb push pics/chelsea.jpg $S/DCIM/Camera/cat.jpg; adb push pics/chelsea.jpg $S/Pictures/cat-copy.jpg; adb push pics/cat2.jpg $S/DCIM/Camera/cat-again.jpg
adb push pics/blurred.jpg $S/DCIM/Camera/blurred.jpg; adb push pics/big.jpg $S/DCIM/Camera/big.jpg; adb push pics/Screenshot_1.png $S/DCIM/Screenshots/
adb push pics/coffee.jpg $W/Media/wa.jpg; adb push README.md $W/Media/voice.opus; adb push README.md $W/Databases/msgstore.db
adb push README.md $S/Download/movie.crdownload; adb push dashcam/build/outputs/apk/debug/dashcam-debug.apk $S/Download/dash.apk; adb push pics/Screenshot_1.png $S/OldGame/me.png
adb shell "dd if=/dev/urandom of=$S/Documents/old-backup.bin bs=1M count=60" 2>/dev/null
adb shell "touch -d 2025-01-01T00:00:00 $S/Download/movie.crdownload $S/DCIM/Camera/blurred.jpg $S/Pictures/Emptied"; adb shell ls -ld $S/Pictures/Emptied
mkcache $D 40; adb shell am start -W -n org.mozilla.firefox/.App >/dev/null; sleep 12; adb shell am force-stop org.mozilla.firefox; mkcache org.mozilla.firefox 25; cachesize start
adb shell appops set --uid $P MANAGE_EXTERNAL_STORAGE allow; adb shell appops set $P GET_USAGE_STATS allow
fresh 18; shot 01-home; down; shot 02-home2; files before
fresh; tapon 'text="Clean now, '; shot 03-ask; tapon 'text="Clean"'; sleep 2; shot 04-cleaned; files cleaned
fresh 14; tapon 'text="Copies, look'; shot 05-photos; fresh; tapon 'text="WhatsApp, Tele'; shot 06-chats
fresh; tapon 'text="Temporary files inside'; shot 07-cache-off
fresh; tapon 'text="Browsers"'; shot 08-browsers; tapon 'text="Delete history and cookies"'; sleep 9; shot 09-firefox
adb shell settings put secure enabled_accessibility_services $P/$P.CacheService; adb shell settings put secure accessibility_enabled 1; fresh; pic 10-home-ready
adb shell am broadcast -n $P/.TestRun >/dev/null; for i in 1 2 3 4 5 6; do sleep 3; pic 11-run$i; done; sleep 20; pic 12-run-end; cachesize after; adb logcat -d -s TESTRUN | tail -2
fresh; down; tapon 'text="(Size, last|[0-9]+ not opened in 3)'; shot 13-apps; tapon 'text="Most internet"'; shot 14-data; tapon 'text="A to Z"'; tapon 'text="Dashcam"'; tapon 'text="Firefox"'; tapon 'text="Uninstall 2'; shot 15-ask1; tapon 'text="OK"'; sleep 4; shot 16-ask2; tapon 'text="Cancel"'; shot 17-after; adb shell pm list packages | grep -E "dashcam|firefox"
fresh; down; down; tapon 'text="Same photo'; shot 18-shrink; tapon 'content-desc="big.jpg"'; tapon 'text="Make 1 smaller'; sleep 8; shot 19-shrunk; adb shell ls -l $S/DCIM/Camera; adb pull $S/DCIM/Camera/big.jpg small.jpg; python3 .github/scripts/exif.py
fresh; down; down; tapon 'text="See what takes'; shot 20-folders; tapon 'text="DCIM"'; shot 21-dcim; back; shot 22-up
fresh; down; down; shot 23-tools; tapon 'text="Automatic cleaning"'; tapon 'text="Clean junk every'; shot 24-auto
adb push README.md $S/Download/later.tmp; adb shell touch -d 2025-01-01T00:00:00 $S/Download/later.tmp; adb shell cmd jobscheduler run -f $P 1; sleep 6; files job
fresh; down; down; tapon 'text="Battery, memory'; shot 25-status
adb logcat -d | grep -E -A14 'FATAL EXCEPTION|ANR in com.example.cleaner' | head -60; true
