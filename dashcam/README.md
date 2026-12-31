# Dashcam

A dashcam and bodycam app for Android. It installs as its own app, next to the others.

- **Cameras**: Back (the road), Front (your face), or Both at once. Both records one video, the road big with your face small in the corner (up to 720p), on phones that can run two cameras together; other phones fall back to the back camera.
- **Keeps filming in the background**: once you press record it keeps going with the screen off, the app closed or swiped away, until you press Stop in the app or in the "Recording" notification.
- **Quality**:
  - Eco: 720p, 24 fps, H.265. Least battery and heat, about 12 MB per minute.
  - Balanced: 1080p, 30 fps, H.265, about 38 MB per minute.
  - High: 1080p, 30 fps, high bitrate, about 90 MB per minute.
  (Phones without an H.265 encoder use H.264, which takes a bit more space.)
- **Loop recording**: films in clips of 1, 3, 5 or 10 minutes and deletes the oldest clips once the videos reach the space you picked (2 to 32 GB). Lock a clip in the viewer to keep it forever. With loop off, recording stops when the phone is nearly full.
- **Full videos**: the short clips of one drive show and play as one full video on the Videos tab, by themselves. Loop recording trims it from the start when space runs out. Save and Share can join it into one MP4 (the picture is copied as is, no quality loss), or take only the part on screen.
- **Private storage**: videos are saved inside the app's private storage, not in the phone gallery. Watch, lock, share, save to the gallery (Movies/Dashcam) or delete them on the Videos tab. Uninstalling the app deletes them.

**Home screen widget** (one row, 4x1): long-press the home screen, Widgets, Dashcam. The arrows switch between Road and Face, and the round red button films in the background without opening the app, with a running timer. Tap it again to stop. The left button opens your clips.

Download `Dashcam.apk` from the newest release. It updates itself (from `dashcam-version.json`).

Tip: on the first run, tap **Allow background recording** so the phone's battery saver doesn't stop long recordings.
