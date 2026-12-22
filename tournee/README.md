# Tournée

Eddy's L'Épicier delivery tours on a map. It installs as its own app.

- **Tours arrive by themselves**: Claude puts each tournée in the private `Claude-apps` repo (`tournees/`), and the app gets it when it comes to the front. A corrected tour replaces the old one and the green stops stay with their client. While a tour is in progress, a new one is only offered (Ouvrir / Plus tard). Several tours in a week (local weeks) stay separate: once one is delivered or its day is past, the next opens, never a finished one. ⋮ > Tournées en ligne lists them all. Needs a GitHub key, pasted once in Réglages: the same one as the Photos app (only `Claude-apps`, Contents: Read and write).
- **Faire ma tournée** (⋮): pick the album shared from the gallery, once all its photos are online. The app publishes a small release in `Claude-apps`, which starts a Claude scheduled task (GitHub event: release published) that follows `tournees/MAKE-A-TOUR.md` there. The app shows Claude's answer, such as stops to check or a missing Schedule.
- **Faire ma comptabilité** (⋮): one report for the week. The week's tour numbers are filled in (local weeks have several); tick the albums with the receipts and pump photos. Works like Faire ma tournée (same scheduled task, a release tagged `compta-demande-…`); Claude follows `tournees/comptabilite/MAKE-A-REPORT.md` in `Claude-apps`. **Mes rapports** lists the PDFs: tap to open, or share one.
- **Retirer cette tournée** (⋮) takes the open tour off the phone. It stays online and does not come back by itself.
- **Or as a file**: tap a `tournee-<n°>.json` and open it with Tournée, or use the folder button. A tour opened from a file is never replaced without asking.
- A tour holds stop n°, client n°, address, phones, time block, coordinates, S/E and notes; never client names.
- **One screen, no scrolling**: pick the day at the top, then one client at a time (← → for the previous / next stop, or tap a pin), and the day's map underneath. The stop in the card is the big pin with a dark ring. Pins are numbered 1, 2, 3… within each time block: blue 8–13, orange 13–17, purple 17–21, green once delivered.
- **The card** is small: stop n°, client n°, time block, ← →, Livré (stamps the time, turns it green; Annuler undoes it), TomTom GO and Google. Long-press the card for a window with all the client's phone numbers (tap one to call).
- **Arrival times** (with the TomTom route): each card shows the estimated arrival. The first stop is reached when its block opens; each next one 16 min after the previous arrival (or after its Livré time) plus the truck drive, never before its own block opens. Under the map, each block shows its start, end and total time. The address, notes and warnings stay in the tour file and the navigation apps.
- **Driving**: the receipt's address (with postal code) is sent, so the navigation app finds the house itself; the pin is only a guide. TomTom GO sends the stop to TomTom GO (or asks which app if it isn't installed), Google sends it to Google Maps.
- **Update button**: the ⤓ button at the top (or ⋮ > Mettre à jour l'app) checks for a new version and installs it. The app also offers new versions by itself when it opens.
- **Truck route**: Eddy's truck (9.15 × 2.60 × 3.60 m, 8.85 t, 6.68 t per axle, 100 km/h) is filled in by default; with a free TomTom key in Réglages, the map switches to TomTom and draws the TomTom truck route for the day (respects height, width, length, weight and axles), with km and driving time. Without a key it shows a dashed line in stop order.

The Livré times, the TomTom key and the GitHub key stay on the phone only. The open tour is kept on the phone, so it works without network.

Download `Tournee.apk` from the newest release. It updates itself (from `tournee-version.json`).

## Tour file (format 1)

`id`, `title`, `dates`, `days` (`key` YYYY-MM-DD, `label`), and `stops` with `n`, `day`,
`block` ("8-13", "13-17" or "17-21"), `client`, `street`, `city`, `postal`, `phones` (list of `number` + `label`), `lat`, `lon`, `s`, `e`,
`note`, `check` (things to verify, joined with " | "), `approx` (pin only roughly placed).

`n` must be unique across the whole tour (1, 2, 3… in day and block order); the card numbers restart per block on their own. A file that repeats `n` is renumbered by the app in day, block, file order, so ← → and Livré still work.
