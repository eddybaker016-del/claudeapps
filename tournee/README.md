# Tournée

Eddy's L'Épicier delivery tours on a map. It installs as its own app.

- **Tours come as a file**: Claude sends each tournée as a small file in the chat (`tournee-<n°>.json`: stop n°, client n°, address, time block, coordinates, S/E, notes; never client names). Tap it and open it with Tournée, or use the folder button in the app. No account, no token, and nothing is stored online.
- **Map**: the day's stops as numbered pins, blue 8–13, orange 13–17, purple 17–21, green once delivered. Tap a pin to jump to its stop; tap an address to see it on the map.
- **Stops**: grouped by time block in tour order. Livré stamps the time and turns the stop green (Annuler undoes it). Long-press the address to copy it. Things to check are in amber.
- **Driving**: TomTom sends the stop to TomTom GO (or asks which app if it isn't installed), Google sends it to Google Maps. "Itinéraire du bloc" sends every stop left in that block to Google Maps.
- **Update button**: the ⤓ button at the top (or ⋮ > Mettre à jour l'app) checks for a new version and installs it. The app also offers new versions by itself when it opens.
- **Truck route**: with a free TomTom key and the truck's measurements in Réglages, the map switches to TomTom and draws the TomTom truck route for the day (respects height, width, length, weight and axles), with km and driving time. Without a key it shows a dashed line in stop order.

The tour and the TomTom key stay on the phone only.

Download `Tournee.apk` from the newest release. It updates itself (from `tournee-version.json`).

## Tour file (format 1)

`id`, `title`, `dates`, `days` (`key` YYYY-MM-DD, `label`), and `stops` with `n`, `day`,
`block` ("8-13", "13-17" or "17-21"), `client`, `street`, `city`, `lat`, `lon`, `s`, `e`,
`note`, `check` (things to verify, joined with " | "), `approx` (pin only roughly placed).
