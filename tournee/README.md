# Tournée

Eddy's L'Épicier delivery tours on a map. It installs as its own app.

- **Tours arrive by themselves**: Claude puts each tournée in Eddy's private online space, and the app gets it when it comes to the front. A corrected tour replaces the old one and the green stops stay with their client. While a tour is in progress, a new one is only offered (Ouvrir / Plus tard). ⋮ > Tournées en ligne lists them all. Needs the private code, pasted once in Réglages.
- **Or as a file**: tap a `tournee-<n°>.json` and open it with Tournée, or use the folder button. A tour opened from a file is never replaced without asking.
- A tour holds stop n°, client n°, address, phones, time block, coordinates, S/E and notes; never client names.
- **One screen, no scrolling**: pick the day at the top, then one client at a time (← → for the previous / next stop, or tap a pin), and the day's map underneath. The stop in the card is the big pin with a dark ring. Pins are numbered 1, 2, 3… within each time block: blue 8–13, orange 13–17, purple 17–21, green once delivered.
- **The card** is small: stop n°, client n°, time block, ← →, Livré (stamps the time, turns it green; Annuler undoes it), TomTom GO and Google. Long-press the card for a window with all the client's phone numbers (tap one to call).
- **Arrival times** (with the TomTom route): each card shows the estimated arrival. The first stop is reached when its block opens; each next one 16 min after the previous arrival (or after its Livré time) plus the truck drive, never before its own block opens. Under the map, each block shows its start, end and total time. The address, notes and warnings stay in the tour file and the navigation apps.
- **Driving**: the receipt's address (with postal code) is sent, so the navigation app finds the house itself; the pin is only a guide. TomTom GO sends the stop to TomTom GO (or asks which app if it isn't installed), Google sends it to Google Maps.
- **Update button**: the ⤓ button at the top (or ⋮ > Mettre à jour l'app) checks for a new version and installs it. The app also offers new versions by itself when it opens.
- **Truck route**: Eddy's truck (9.15 × 2.60 × 3.60 m, 8.85 t, 6.68 t per axle, 100 km/h) is filled in by default; with a free TomTom key in Réglages, the map switches to TomTom and draws the TomTom truck route for the day (respects height, width, length, weight and axles), with km and driving time. Without a key it shows a dashed line in stop order.

The Livré times, the TomTom key and the tour code stay on the phone only. The open tour is kept on the phone, so it works without network.

Download `Tournee.apk` from the newest release. It updates itself (from `tournee-version.json`).

## Online space (`cloud/`)

A read-only Cloudflare Worker (`tournee`, `cloud/worker.js`) in front of a D1 database (`tournee`, `cloud/schema.sql`), on Eddy's own account. Every request needs the private code; the Worker only holds its SHA-256 (secret `CODE_SHA256`). The code is never in this repo.

To put a tour online or correct it: `python3 tournee/cloud/publish.py <file>` checks the file and prints the code to run with the Cloudflare connector's `execute` tool. Same `id` = correction. To change the private code: set `CODE_SHA256` to the SHA-256 of the new code (capital letters and digits only) and paste the new code in Réglages.

## Tour file (format 1)

`id`, `title`, `dates`, `days` (`key` YYYY-MM-DD, `label`), and `stops` with `n`, `day`,
`block` ("8-13", "13-17" or "17-21"), `client`, `street`, `city`, `postal`, `phones` (list of `number` + `label`), `lat`, `lon`, `s`, `e`,
`note`, `check` (things to verify, joined with " | "), `approx` (pin only roughly placed).

`n` must be unique across the whole tour (1, 2, 3… in day and block order); the card numbers restart per block on their own. A file that repeats `n` is renumbered by the app in day, block, file order, so ← → and Livré still work.
