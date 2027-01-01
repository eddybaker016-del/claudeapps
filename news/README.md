# News

A news reader for RSS feeds, in four tabs: Economy, Canada & Québec, USA and Global. Needs Android 8 or newer.

## What it does

- Each tab mixes its sources, newest first. A story that two sources carry shows once. Tap a source's name to see only that one.
- Pictures show when the feed has them. CNBC, Al Jazeera and DW have none.
- Tap a story to read it on the news site, in a browser window over the app. The bookmark keeps a story under **Saved**.
- **Feeds** turns a source off, or adds one: type a feed address, or just the site's address if the site names its feed.
- The last stories loaded stay on the phone, so the app opens without internet too.

## Where things are

| File | What |
|---|---|
| `Feeds.kt` | The built-in sources. All 28 were opened and read on January 1, 2027 |
| `Parser.kt` | Reads RSS, RDF and Atom, picks the picture, merges the sources |
| `Store.kt` | Settings, saved stories and the last loaded stories, as files on the phone |
| `NewsModel.kt` | What is loaded and when |

## Mobile data

Only the open tab loads, and only what is older than 15 minutes (pull down to load now). Some papers put photos of up to 5 MB in their feed; `Pictures` asks their servers for a screen size copy instead, and falls back to the original if that fails.

## Good to know

- The Wall Street Journal and the New York Times show headlines for free, but most full articles need a subscription.
- National Post and Montreal Gazette refuse RSS readers, and CNN has no working feed.
- Nothing is sent anywhere: the app only asks the news sites for their feeds and pictures, and GitHub for updates.
- The font is Archivo (`FONT-LICENSE.txt`).

## Update

Updates itself from this repo's Releases (`News.apk`, `news-version.json`).
