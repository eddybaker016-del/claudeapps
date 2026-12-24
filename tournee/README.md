# Tournée

Eddy's L'Épicier delivery tours on a map. It installs as its own app.

- **Tours arrive by themselves**: Claude puts each tournée in the private `Claude-apps` repo (`tournees/`), and the app gets it when it comes to the front. A corrected tour replaces the old one and the green stops stay with their client. While a tour is in progress, a new one is only offered (Ouvrir / Plus tard). Several tours in a week (local weeks) stay separate: once one is delivered or its day is past, the next opens, never a finished one. ⋮ > Tournées en ligne lists them all. Needs a GitHub key, pasted once in Réglages: the same one as the Photos app (only `Claude-apps`, Contents: Read and write).
- **Faire ma tournée** (⋮): pick the album shared from the gallery, once all its photos are online. The app publishes a small release in `Claude-apps`, which starts a Claude scheduled task (GitHub event: release published) that follows `tournees/MAKE-A-TOUR.md` there. The app shows Claude's answer, such as stops to check or a missing Schedule.
- **Faire ma comptabilité** (⋮): one report for the week. The week's tour numbers are filled in (local weeks have several); tick the albums with the receipts and pump photos. Works like Faire ma tournée (same scheduled task, a release tagged `compta-demande-…`); Claude follows `tournees/comptabilite/MAKE-A-REPORT.md` in `Claude-apps`. **Mes rapports** lists the PDFs: tap to open, or share one.
- **Retirer cette tournée** (⋮) takes the open tour off the phone. It stays online and does not come back by itself.
- **Supprimer** (the bin in Tournées en ligne and Mes rapports) deletes a tour or a report from `Claude-apps`, after a question. A report's data goes with it, so its receipts can be used again; the shared photos stay. A tour open on the phone stays open. The git history still has deleted files.
- **Or as a file**: tap a `tournee-<n°>.json` and open it with Tournée, or use ⋮ > Ouvrir un fichier. A tour opened from a file is never replaced without asking.
- A tour holds stop n°, client n°, address, phones, time block, coordinates, S/E and notes; never client names.
- **The list** is the main screen: every client of the day with all the info on the papers, grouped by time block (blue 8–13, orange 13–17, purple 17–21): stop n° (restarts at 1 per block), client n°, arrival, money to collect or a call to make first (yellow, as written on the Schedule), address (tap to copy), phones (tap to call), S / E, notes, things to check, then Livré, TomTom GO and Google. A delivered client turns green and keeps its size and place (Annuler undoes it); a tap on a block's title closes or reopens it (nothing closes on its own, and a client picked on the map reopens its block), and the titles scroll away with the list. It opens at the next client.
- **Carte** opens the day's map on the whole screen. Liste (or the phone's back button) returns to the list; tapping a pin opens the list at that client. The road to the next client stands out, the part already driven fades.
- **Arrival times follow the real time** (needs the TomTom key). Today: from the last Livré, the truck drive with live traffic plus 16 min per client, never earlier than now or than the block's opening. Traffic is asked again when the app opens, after each Livré and every 5 minutes while it's on screen (the free TomTom key allows far more). Without network, the last known times stay and a line at the top says so. The phone's position isn't used. Another day's times are planned ones, without traffic. Under the arrival: how long before the block closes ("45 min avant 13 h", amber under 30 min), or after it when late ("12 min après 13 h", red). Each block's title shows when it ends and how long it takes.
- **Contacts** (the phone icon beside ⋮): the people at work, each with a button that opens the phone app and one that opens the messages app, with the number filled in. Nothing is dialled or sent by itself. The names and numbers are in `tournees/contacts.json` in the private `Claude-apps` repo, never in this public one; the app downloads them when it opens and keeps them for use without network.
- **Driving**: the receipt's address (with postal code) is sent, so the navigation app finds the house itself; the pin is only a guide. TomTom GO sends the stop to TomTom GO (or asks which app if it isn't installed), Google sends it to Google Maps.
- **Updates**: ⋮ > Mettre à jour l'app checks for a new version and installs it. The app also offers new versions by itself when it opens.
- **Truck route**: Eddy's truck (9.15 × 2.60 × 3.60 m, 8.85 t, 6.68 t per axle, 100 km/h) is filled in by default; with a free TomTom key in Réglages, the map switches to TomTom and draws the TomTom truck route for the day (respects height, width, length, weight and axles), with km and driving time. Without a key it shows a dashed line in stop order.

The lettering is Overpass (SIL Open Font License, `src/main/assets/Overpass-OFL.txt`).

The Livré times, the TomTom key and the GitHub key stay on the phone only. The open tour is kept on the phone, so it works without network.

Download `Tournee.apk` from the newest release. It updates itself (from `tournee-version.json`).

## Tour file (format 1)

`id`, `title`, `dates`, `days` (`key` YYYY-MM-DD, `label`), and `stops` with `n`, `day`,
`block` ("8-13", "13-17" or "17-21"), `client`, `street`, `city`, `postal`, `phones` (list of `number` + `label`), `lat`, `lon`, `s`, `e`,
`note`, `check` (things to verify, joined with " | "), `approx` (pin only roughly placed).

`n` must be unique across the whole tour (1, 2, 3… in day and block order); the card numbers restart per block on their own. A file that repeats `n` is renumbered by the app in day, block, file order, so ← → and Livré still work.
