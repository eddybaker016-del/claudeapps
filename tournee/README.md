# Tournée

Eddy's L'Épicier delivery tours on a map. It installs as its own app.

- **Tours arrive by themselves**: Claude saves each tournée as a small file in the `tournees/` folder of the private `Claude-apps` repo (stop n°, client n°, address, time block, coordinates, S/E, notes; never client names). The app loads the newest one when it opens, and ↻ refreshes. ⋮ > Autres tournées opens an older one; ⋮ > Ouvrir un fichier is a backup way in.
- **No token to paste**: RoadTrace lends its GitHub token to this app (only to apps signed with the same key). A token can also be pasted in Réglages.
- **Map**: the day's stops as numbered pins, blue 8–13, orange 13–17, purple 17–21, green once delivered. Tap a pin to jump to its stop; tap an address to see it on the map.
- **Stops**: grouped by time block in tour order. Livré stamps the time and turns the stop green (Annuler undoes it). Long-press the address to copy it. Things to check are in amber.
- **Driving**: TomTom sends the stop to TomTom GO (or asks which app if it isn't installed), Google sends it to Google Maps. "Itinéraire du bloc" sends every stop left in that block to Google Maps.
- **Truck route**: with a free TomTom key and the truck's measurements in Réglages, the map switches to TomTom and draws the TomTom truck route for the day (respects height, width, length, weight and axles), with km and driving time. Without a key it shows a dashed line in stop order.

The TomTom key and GitHub token stay on the phone only.

Download `Tournee.apk` from the newest release. It updates itself (from `tournee-version.json`).
