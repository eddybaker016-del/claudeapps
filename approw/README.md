# App Row (shown as "Widget" on the phone)

A home screen widget for your apps. It installs as its own app, called **Widget** on the phone since December 2026. The folder, package name and `AppRow.apk` keep the old name so updates install over it.

- **Rows of apps**: each widget holds up to 5 rows of up to 6 apps. Tap an icon to open the app. Place as many widgets as you like; each has its own setup.
- **Bigger icons when a row has fewer apps**: every row has its own icon size. Auto makes the icons as big as the widget allows, or pick Small, Medium, Large, Huge or any size with the slider (24 to 160 dp). If a size doesn't fit, the icons shrink to fit until you make the widget bigger.
- **Look**: show or hide app names, lines between rows, spread icons across the row or line them up in 6 columns, background colour and how see-through it is.
- **Editing**: the editor opens when you add the widget. Later, long-press the widget and tap Settings, or open the Widget app and tap the widget.

## All apps by category

Code: [`allapps`](src/main/java/com/example/approw/allapps), separate from the rows widget.

An **All apps** button for the home screen, the size of an app icon, opens a screen with every app on the phone under your own categories.

- **Categories**: apps are sorted automatically at first. Tap Edit to add, rename, reorder or delete categories, or to move several apps at once. Touch and hold an app to move just that one.
- **Hidden apps**: touch and hold an app, then Hide. Find them again under Edit, Hidden apps. Hiding only tidies this screen; the app stays installed.
- **In the bottom bar**: widgets can't go there, but the **All apps** icon from the phone's app list can.
- The phone's own swipe-up screen can't be changed by an app, so it stays as it is.

Add it: open Widget and tap **Add a widget to the home screen**, or long-press the home screen, Widgets, Widget.

## Calendar and agenda

Code: [`calendar`](src/main/java/com/example/approw/calendar), separate from the other widgets.

- **Calendar**: a full month with the events written in their days. The whole square takes the colour of the event: blue for work and appointments, pink for birthdays, yellow for bills, purple for the rest. The arrows change the month; tapping the title goes back to this month and looks for new events. When more events fall on a day than fit, the day number says how many more (`5 +2`).
- **Agenda**: every event from today on, in a list that scrolls. Repeating events show their next times only.
- **Nothing to type or set**: Eddy tells Claude, and Claude writes the event in the private repo. The widgets look for changes about every 15 minutes and keep the last copy when offline.
- **Its own key**: the app reads the private repo itself (`Cloud.kt`). It takes the key from RoadTrace once if that is installed, or Eddy pastes a read-only one under **Connect to Claude**. After that RoadTrace is not needed.

Download `AppRow.apk` from the newest release. It updates itself (from `approw-version.json`).

## Pills

A pill reminder with its own icon and a one-row home screen widget. Code in the `pills` package.

- **Reminder:** at pill time the phone rings, then again every 10 minutes until **Taken** is tapped. **Snooze** keeps it quiet for 30 minutes. It rings from the phone itself, without internet, also after a restart.
- **Widget:** every pill with its next time. A due pill turns white: tap it when taken. Zz snoozes.
- **App:** how many pills are left and for how many days (yellow at 7 days or less), Undo, Skip this one, and plus and minus to correct the count.
- **Claude:** nothing is typed on the phone. Claude writes the list in `pills/pills.json` of a private repo; the app gets it with the same key as the calendar (about every 15 minutes, and when the app opens). The format is described next to that file.

The list is private: never put real medications in this public repo, not even in tests or examples.

`Logic.kt` holds the rules (tested in `LogicTest`), `Pills.kt` the alarm and notification, `PillsWidget.kt` the widget.
