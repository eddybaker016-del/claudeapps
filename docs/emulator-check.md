# Trying an app without a phone

GitHub's computers can run an Android emulator. Use a branch of its own for it, never `main`, and delete that branch afterwards: the weekly cleanup only removes branches that were merged.

1. Make a branch named `tmp-emulator-...` from the work you want to try.
2. On that branch only, replace `.github/workflows/build-check.yml` with the workflow below and put what to try in `.github/scripts/emu.sh`.
3. Push. The run's `out` folder has the screenshots.

```yaml
name: Build check
on:
  push:
    branches: [tmp-emulator-NAME]
permissions:
  contents: read
jobs:
  emu:
    runs-on: ubuntu-latest
    timeout-minutes: 20
    steps:
      # The same checkout, setup-java and setup-gradle steps as in build-check.yml on main.
      - timeout-minutes: 17
        run: |
          set -x
          echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules
          sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm
          echo "sdk.dir=$ANDROID_HOME" > local.properties
          gradle :dashcam:assembleDebug -q
          (yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager emulator platform-tools "system-images;android-34;google_apis;x86_64") > /dev/null
          echo no | $ANDROID_HOME/cmdline-tools/latest/bin/avdmanager create avd -n t -k "system-images;android-34;google_apis;x86_64" -d pixel_6
          export PATH=$PATH:$ANDROID_HOME/platform-tools ANDROID_AVD_HOME=$HOME/.config/.android/avd
          adb start-server
          $ANDROID_HOME/emulator/emulator -avd t -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -partition-size 3000 -gpu swiftshader_indirect > emu.txt 2>&1 &
          for i in $(seq 40); do sleep 4; kill -0 $! || { cat emu.txt; exit 1; }; [ "$(timeout 5 adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; [ $i = 40 ] && { tail -40 emu.txt; exit 1; }; done; sleep 8
          bash .github/scripts/emu.sh
      # Then the upload-artifact step from build-check.yml, with `path: out` and `if: always()`.
```

What helps in `emu.sh`:

- `adb install` the APK, then `adb shell am start -n <package>/.MainActivity`.
- `adb exec-out screencap -p > out/name.png` takes a screenshot.
- `adb shell uiautomator dump /sdcard/u.xml` lists every text and button with its place on the screen, for `adb shell input tap X Y`.
- `adb shell pm grant <package> android.permission.CAMERA` gives a permission without the question.
- `adb logcat -d | grep -A12 'FATAL EXCEPTION'` shows a crash.
- To put a widget on the home screen, add a small activity to `src/debug` that calls `requestPinAppWidget`, then tap Add.
