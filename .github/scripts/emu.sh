set -x
P=com.example.dashcam
adb install -r dashcam/build/outputs/apk/debug/dashcam-debug.apk; adb install -r dashcam/build/outputs/apk/androidTest/debug/dashcam-debug-androidTest.apk
for f in clips/*.mp4; do adb push $f /data/local/tmp/; done
adb shell run-as $P mkdir -p files/clips
i=0; for c in back front; do for t in 18-00-00:18.00.08 18-00-08:18.00.16 18-00-16:18.00.24; do s=${t%%:*}; e=$(echo ${t##*:} | cut -c1-5 | tr -d .)
 n=2026-12-30_${s}_$c.mp4; [ $c = front ] && n=2026-12-30_19${s#18}_$c.mp4 && e=19${e#18}
 k=$(( i%3 + 1 )); i=$((i+1))
 adb shell "run-as $P cp /data/local/tmp/$c$k.mp4 files/clips/$n; run-as $P touch -t 20261230$e.${t##*.} files/clips/$n"; done; done
adb shell run-as $P ls -l files/clips
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee ins.txt
adb logcat -d | grep JOIN
adb shell ls -l /sdcard/Movies/Dashcam
mkdir -p out; for c in back front; do adb pull /sdcard/Android/data/$P/files/$c.mp4 out/; ffprobe -v error -show_entries stream=codec_name,duration,nb_frames:stream_side_data=rotation out/$c.mp4; ffmpeg -nostdin -y -v error -i out/$c.mp4 -f null - && echo DECODE_OK $c; done
adb shell am start -W -n $P/.MainActivity -a $P.CLIPS; sleep 4
txt(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -oE '(text|content-desc)="[^"]+"' | sort -u | tr '\n' ' '; echo; }
adb shell pm grant $P android.permission.CAMERA; adb exec-out screencap -p > out/1.png; echo LIST; txt
W=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); X=${W%x*}; Y=${W#*x}
B=$(adb shell cat /sdcard/u.xml | grep -oE 'text="[^"]*Back camera[^"]*"[^>]*bounds="\[[0-9]+,[0-9]+\]' | head -1 | grep -oE '[0-9]+,[0-9]+' | tail -1); adb shell screenrecord --time-limit 14 --size 540x1200 /sdcard/r.mp4 & sleep 1; adb shell input tap $(( ${B%,*}+20 )) $(( ${B#*,}+10 ))
shot(){ adb exec-out screencap -p > out/$1.png; ffmpeg -nostdin -y -v error -i out/$1.png -vf scale=240:-1 -q:v 6 out/$1.jpg; { set +x; } 2>/dev/null; echo "IMG $1 $(base64 -w0 out/$1.jpg)"; set -x; }
at(){ adb shell cat /sdcard/u.xml | tr '>' '\n' | grep "$1" | grep -oE '\[[0-9]+,[0-9]+\]' | head -1 | tr -d '[]'; }
sleep 17; adb pull /sdcard/r.mp4 out/; echo RECORDED; ffprobe -v error -show_entries format=duration out/r.mp4
ffmpeg -nostdin -i out/r.mp4 -vf "fps=30,crop=100:100:100:300,signalstats,metadata=print:key=lavfi.signalstats.YAVG:file=out/y.txt" -f null - 2>/dev/null
paste -d' ' - - < out/y.txt | awk '{split($3,t,":"); split($4,y,"="); v=int(y[2]); if(v!=p){print "LUMA t=" t[2], v; p=v}}' | head -60
sleep 9; echo PLAYER_END; txt
adb shell input tap $((X/2)) $((Y*95/100)); sleep 2; shot d; txt; adb shell input tap $((X/2)) $((Y/2)); sleep 1; shot e
adb shell input tap $((X/2)) $((Y/3)); sleep 0.5; adb shell input tap $((X/2)) $((Y/2)); sleep 1; txt; shot f
D=$(at 'Save to phone'); adb shell input tap $(( ${D%,*}+40 )) $(( ${D#*,}+40 )); sleep 1; echo ASK; txt; shot g
F=$(at 'Full video,'); adb shell input tap $(( ${F%,*}+40 )) $(( ${F#*,}+15 )); sleep 3; shot h; adb shell ls -l /sdcard/Movies/Dashcam
adb logcat -d | grep -A15 'FATAL EXCEPTION'; true
