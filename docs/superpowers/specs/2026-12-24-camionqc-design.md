# Camion QC: design

Status: waiting for Eddy's approval. Nothing is built.

## Why
Truck GPS apps often treat "no trucks, except local delivery" as a closed road and send the driver on a huge detour, even when the delivery is on that road. Quebec's own map shows the truck rules but its directions ignore them. Eddy wants to type addresses and get a route that follows Quebec's truck rules, local delivery included.

## Goals
- One or several addresses in, a legal truck route out, for all of southern Quebec.
- Local-delivery roads are used when a stop is there, and never to pass through.
- The app says why it uses a restricted road, and why a detour is needed.
- Works without network once the map is on the phone (address search and the background map need network).
- French voice guidance, new route when the driver leaves the line.

## Non-goals
Live traffic, best order of stops, roads outside Quebec, seasonal thaw weights, hazardous goods, iPhone, any change to RoadTrace or Tournée.

## Failure even if it works
Showing a route as legal when a rule on it is unknown or could not be placed. Every doubt is shown, never hidden.

## The rules, as Quebec writes them
Sources: [heavy vehicle signs](https://www.quebec.ca/transports/circulation-securite-routiere/signalisation-routiere/panneaux/vehicules-lourds), [guide to no-truck roads](https://www.transports.gouv.qc.ca/fr/entreprises-partenaires/ent-camionnage/circulation-vehicules-lourds/Documents/Guide_routes_interdites.pdf). Signs always win.
- A local delivery is one at a place that cannot be reached without entering a no-truck zone. A stop reachable by an authorized road must be reached that way, even if it is longer.
- No-truck roads that touch form one zone. Another zone needs its own delivery.
- After the delivery the truck goes on to an authorized road. It does not have to leave the way it came.
- The truck's own base counts like a delivery.

| Quebec class | In the app |
|---|---|
| Transit | preferred |
| Restreint | allowed, less preferred, shown with its remark |
| Partiellement interdit | weight, length and axle limits compared with the truck; over the limit = local delivery only; dates and hours checked for the planned time |
| Interdit (sauf livraison locale) | local delivery only |
| Non classifié, or not in the file | OpenStreetMap's own truck tags; small streets avoided |

Height, width and bridge weight limits come from OpenStreetMap and always apply. They are incomplete, and the app says so. Quebec's bridge load list may not be modified or mixed in (CC BY-ND), so it is only a link to open Quebec's map.

A partial ban that cannot be read (text only) is treated as local delivery only and marked "à vérifier".

## Approaches
1. **Valhalla on the phone with our own Quebec map (chosen).** The engine already has a "local delivery only" flag per road for trucks. No server, no key, no monthly cost, works offline. Costs: a map download, and the work of placing Quebec's rules on OpenStreetMap's roads.
2. Valhalla on a server. Same routes and a small app, but a server to pay for and keep running, and no route without network.
3. HERE or TomTom with a key. Least work and has traffic, but their local-delivery handling is the problem Eddy wants to escape, and Quebec's file cannot be put in.

Tried on 2026-12-24 with Valhalla 3.9.3 on a made-up map: passing through took the 13 km legal road instead of the 5 km local one; a stop inside used the local road, and could leave by the other side; a 5 t limit "except local" blocked an 8.85 t truck passing by, not a 4 t one, and let the 8.85 t one stop there. It also showed two traps, both handled below: a stop on a fully banned road is silently moved to another road, and hour-based rules were not applied by the engine.

## Parts
**Map builder** (`camionqc/data`, Python, runs on GitHub monthly and by hand)
- Downloads the OpenStreetMap extract of Quebec and Quebec's truck file.
- Places each truck segment on the matching roads by map matching, splits a road where the class changes, and checks street names.
- Writes the engine's map, a rules table (one line per road: class, limits, dates, bylaw, remark), and a report of what could not be placed.
- Refuses to publish if the placed share falls under the agreed level, or more than 2 points under the last map.
- Publishes on a fixed release, `camionqc-map`, never marked latest.

**App** (`camionqc`, own icon, package `com.example.camionqc`, updates itself like the others)
- *Engine*: asks Valhalla for the route, then for the list of roads on it.
- *Judge*: reads every road of the route against the rules table, on its own, without trusting the engine. It finds each stretch of no-truck road and decides: a stop is on it (fine), avoidable (route again without it), or the only way (kept, and said so). It also checks hours, and that the route ends within 60 m of the stop.
- *Screens*: trip (stops, truck), route on the map with the reasons, driving.

## What Eddy sees
```
 Trajet                         Camion 8,85 t  3,60 m
 1  Départ : ma position
 2  123 rue Principale, Exempleville
 3  45 rang Exemple, Exempleville       [+ Arrêt]
 ----------------------------------------------------
 [ map: green = truck route, blue = other road,
        orange = local delivery, red = to check ]
 42 km · 51 min
 🟠 Rue Principale, 0,6 km : livraison locale, arrêt 2
 🔀 Détour de 7 km : ch. Exemple interdit au transit
 🔴 Rang Exemple : règle à vérifier, suivez les panneaux
 Carte de décembre 2026 · les panneaux ont priorité
                                   [ Conduire ]
```
The detour line compares with the same trip without Quebec's rules, and appears from 2 km.

## Constraints
- French screens and voice, like Tournée and the road signs.
- Truck filled in with what Tournée has: 3.60 × 2.60 × 9.15 m, 8.85 t, 6.68 t per axle, 100 km/h. Axles: 2, editable.
- `claudeapps` is public: no client address, real trip or position in the code, tests, reports or logs.
- Typed addresses go to Quebec's own address service only. Stops, routes and positions stay on the phone.
- Credits shown in the app: © OpenStreetMap contributors (ODbL), Gouvernement du Québec (CC BY 4.0).

## Order of the work
1. The map, and Eddy's real trips drawn next to what Eddy's GPS did. **Eddy decides here if the routes are good enough to go on.**
2. The app: addresses, route, reasons.
3. Driving with voice.

## Limits said in the app
Quebec says its file has no legal value and may contain errors. Bridge heights are incomplete. No traffic. The driver follows the signs.

## Left to the builder
File layout inside the app, wording, colors, timings.
