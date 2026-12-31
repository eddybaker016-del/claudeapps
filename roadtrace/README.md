# RoadTrace

Paints every street you have driven red on a map. It installs as its own app.

- **Records by itself**: there's no Start button. When the phone starts moving, RoadTrace starts a trip; it ends after 10 minutes standing still. GPS stays on all the time, also when you stand still, so no start is missed; this uses more battery. Pause it or turn it off from the ⋮ menu. It needs location "Allow all the time" and battery "Unrestricted" (the setup screen walks you through it).
- **A trip is missing?** Open Sync in the ⋮ menu: under Recorder you see what it did lately and when Android stopped the app. If Android kills the recorder, the hourly sync starts it again.
- **Walks too**: any trip that moves 150 m or more is kept. Red lines only go on roads.
- **Pause**: in the ⋮ menu, pause for 1, 3, 5 or 8 hours (the notification pauses for 1 hour). It starts again by itself.
- **Red streets**: drives are uploaded to your private `Claude-apps` repo, matched to the road map there, and the app pulls the result back a few minutes later. Lines follow the centre of the road, one-way streets get arrows, and each street turns red once (the first drive wins). When a long gap could be more than one road, it's left blank and you pick the right option.
- **Red line button** (the only sync button on the map): uploads what's new and signals Claude's scheduled task to make the red line now, instead of waiting for the next run. It publishes a small release tagged `redline-request-...` in the private repo, and the lines appear by themselves a few minutes later. With no internet, the signal goes out with the next sync.
- **Cities**: a city, town or village turns red once your red line enters its official border. Tap a name to see its border and the date and time of each visit. A visit runs from driving in to driving out, so parking overnight is one visit. Borders come from OpenStreetMap and stay on the phone; with no internet they wait for the next sync. **Search cities** in the ⋮ menu answers "have you been there?" for any city or town, and puts a temporary pin on the city you pick, until you close its panel.
- **Pins**: drop pins with a title, note, photos and a colour. Tap a pin to see a small card, hold it to edit.
- **Sync**: works offline; uploads wait and retry. Sync in the ⋮ menu (or holding the red button) shows the log in plain words and can sync without signalling Claude.
- **Calendar events for App Row**: hands App Row the events from `calendar/events.json` in the private repo, only to apps signed with the same key. The GitHub token stays in RoadTrace.
- **Map**: OpenFreeMap (online, cached on the phone).

Setup: in Settings, paste a fine-grained GitHub token that can write to the private `Claude-apps` repo. Drive data never goes into this public repo.

Download `RoadTrace.apk` from the newest release. It updates itself (from `roadtrace-version.json`).
