# App Row

A home screen widget for your apps. It installs as its own app called App Row.

- **Rows of apps**: each widget holds up to 5 rows of up to 6 apps. Tap an icon to open the app. Place as many widgets as you like; each has its own setup.
- **Bigger icons when a row has fewer apps**: every row has its own icon size. Auto makes the icons as big as the widget allows, or pick Small, Medium, Large, Huge or any size with the slider (24 to 160 dp). If a size doesn't fit, the icons shrink to fit until you make the widget bigger.
- **Look**: show or hide app names, lines between rows, spread icons across the row or line them up in 6 columns, background colour and how see-through it is.
- **Editing**: the editor opens when you add the widget. Later, long-press the widget and tap Settings, or open the App Row app and tap the widget.

## All apps by category

Code: [`allapps`](src/main/java/com/example/approw/allapps), separate from the rows widget.

An **All apps** button for the home screen, the size of an app icon, opens a screen with every app on the phone under your own categories.

- **Categories**: apps are sorted automatically at first. Tap Edit to add, rename, reorder or delete categories, or to move several apps at once. Touch and hold an app to move just that one.
- **Hidden apps**: touch and hold an app, then Hide. Find them again under Edit, Hidden apps. Hiding only tidies this screen; the app stays installed.
- **In the bottom bar**: widgets can't go there, but the **All apps** icon from the phone's app list can.
- The phone's own swipe-up screen can't be changed by an app, so it stays as it is.

Add it: open App Row and tap **Add a widget to the home screen**, or long-press the home screen, Widgets, App Row.

Download `AppRow.apk` from the newest release. It updates itself (from `approw-version.json`).
