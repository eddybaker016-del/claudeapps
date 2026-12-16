# RoadTrace

Paints every street you have driven red on a map. It installs as its own app.

- **Records by itself**: there's no Start button. When the phone starts moving, RoadTrace starts a trip; it ends after 10 minutes standing still. GPS is off while you're parked, so it saves battery. It needs location "Allow all the time" and battery "Unrestricted" (the setup screen walks you through it).
- **Walks too**: any trip that moves 150 m or more is kept. Red lines only go on roads.
- **Pause**: in the ⋮ menu, pause for 1, 3, 5 or 8 hours (the notification pauses for 1 hour). It starts again by itself.
- **Red streets**: drives are uploaded to your private `Claude-apps` repo, matched to the road map there, and the app pulls the result back a few minutes later. Lines follow the centre of the road, one-way streets get arrows, and each street turns red once (the first drive wins). When a long gap could be more than one road, it's left blank and you pick the right option.
- **Pins**: drop pins with a title, note, photos and a colour. Tap a pin to see a small card, hold it to edit.
- **Sync**: works offline; uploads wait and retry. Long-press Sync to see the log in plain words.
- **Map**: OpenFreeMap (online, cached on the phone).

Setup: in Settings, paste a fine-grained GitHub token that can write to the private `Claude-apps` repo. Drive data never goes into this public repo. RoadTrace lends this token to the Tournée app (same signing key only), so it isn't pasted twice.

Download `RoadTrace.apk` from the newest release. It updates itself (from `roadtrace-version.json`).
