# WeatherApp

A lightweight and fast Android weather app built with only the Android SDK. It has no third-party
dependencies and needs no API keys.

## Download

Get the latest signed APK from the
[Releases page](https://github.com/Manyeeter/weatherapp/releases/latest).

Direct link for version 1.5.1:
[WeatherApp-1.5.1.apk](https://github.com/Manyeeter/weatherapp/releases/latest/download/WeatherApp-1.5.1.apk)

Requirements: Android 8.0 (API 26) or newer. The APK is signed, so it installs on any supported
phone or tablet.

To install:
1. Open the APK link on your Android device.
2. Allow installs from your browser when Android asks.
3. Open the downloaded file and tap Install.

## Features
- City search with multiple matches (geocoding via Open-Meteo); submit with the keyboard search key
- Location icon inside the search bar (coarse location permission); shows the closest city name, not "My location"
- When the app opens on the current location page, the current location is updated again
- Current temperature, condition, feels-like, high/low
- Details: feels-like, humidity, wind and direction, gusts, pressure, visibility, UV index,
  dew point, precipitation, rain chance, cloud cover, sunrise, sunset, air quality (European AQI)
- 24-hour hourly forecast with rain chance
- Sun card with a 24-hour sun-path arch: sunrise and sunset markers on the arch, their times
  labelled on the arch, and a sun dot at the current time
- 7-day forecast with high/low and rain chance
- Saved places (up to 10) stored on the device; each place is a swipeable page
  - Swipe left/right or tap the page dots under the search bar to change city
  - Star icon button (☆/★) saves or removes the current city
  - Temporary pages (a searched or located city that is not saved) have a ✕ close button
- Weather map page (map icon in the header): scrollable and zoomable world map with
  weather layers (temperature, rain, wind, clouds, UV index, humidity, air quality),
  a color legend, and a search bar that zooms to the searched city
  - Base map: ArcGIS online tiles; weather layer values: Open-Meteo (no API key)
  - Drag to pan, pinch or double-tap to zoom, or use the + / − buttons; a marker shows
    the searched city
  - Wind layer shows arrows for the wind direction; longer arrows mean faster wind
  - When zoomed in to about the size of the Netherlands, the map shows the measured value at places on the map
  - Weather layer colours stay the same at a place at every zoom level
  - Hazard event layers (earthquakes, volcanoes, wildfires, floods, cyclones) show events from
    the last week by default; the Show older events button under the layer strip allows
    1 month, 3 months or 1 year
- Daily weather notification: one notification each morning at 7:00 with the weather of the day
  for the active place; turn it on or off in Settings
- Pull down at the top of a page to refresh (no refresh button)
- Settings page (gear icon): units (temperature, wind, pressure, precipitation, visibility,
  clock format), auto-refresh interval, refresh on open, update-check frequency and a manual
  "Check for updates now" button, clear cache, about, reset settings
- In-app updates: checks GitHub Releases (daily by default, Off/Daily/Weekly/Monthly). When a newer
  version exists, it downloads the APK in the app and opens the Android installer (one confirmation
  tap; Android needs "install unknown apps" permission for self-updates)
- Appearance menu with Omarchy-based themes (Sandstone, Tide, Ember, Moss, Paper), each with a
  dark and light variation; follows the device dark/light mode automatically, with a
  Follow system / Dark / Light override; weather-tinted background toggle
- Launcher icon: orange cloud wireframe with a yellow lightning bolt
- Offline cache per place: shows the last data at once, marks it "Offline" when stale
- Background gradient and system bars change with the theme and weather and day/night
- Very small APK, fast startup, minimal battery/data use

## Data sources and permissions

The app uses free public services that need no API key:

- Weather, air quality and city search: [Open-Meteo](https://open-meteo.com/)
- Backup weather data: [met.no](https://www.met.no/) and [wttr.in](https://wttr.in/)
- City search backup: [Nominatim](https://nominatim.openstreetmap.org/)
- Map tiles: [ArcGIS Online](https://server.arcgisonline.com/) (Esri)
- Hazard events: [USGS](https://earthquake.usgs.gov/), [EMSC](https://www.seismicportal.eu/),
  [GDACS](https://www.gdacs.org/), [Smithsonian](https://volcano.si.edu/),
  [NASA EONET](https://eonet.gsfc.nasa.gov/)

Permissions:
- Internet: needed for weather data and map tiles.
- Coarse location: used only when you tap the location icon in the search bar. The app does not
  store your location.
- Notifications: used only for the optional daily weather notification. On Android 13 and newer,
  the app asks for this permission when you turn the notification on.
- Run at startup: used only to set the daily notification again after a reboot.
- Install unknown apps: used only for in-app updates from GitHub Releases.

Privacy: the app has no accounts and no tracking. Saved places and settings stay on your device.

## Build

Requirements: JDK 17 and the Android SDK (compile SDK 35, build tools 35.0.0). Set `ANDROID_HOME`
to your Android SDK folder. The Gradle wrapper downloads Gradle 8.11.1 for you.

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

For a release build, add a file `keystore.properties` in the project root (it is not committed):

```properties
storeFile=keystore/weatherapp-release.jks
storePassword=your-password
keyAlias=weatherapp
keyPassword=your-password
```

Then run:

```bash
./gradlew assembleRelease
```

Release APK (signed): `app/build/outputs/apk/release/app-release.apk`

## Project structure

- `app/src/main/java/com/manyeeter/weatherapp/`: Java source files
- `app/src/main/res/`: layouts, themes, icons and strings
- `app/src/main/AndroidManifest.xml`: app components and permissions
- `app/build.gradle`: app settings and release signing config
- `gradle/wrapper/`, `gradlew`, `gradlew.bat`: Gradle wrapper

## License

MIT License. See [LICENSE](LICENSE).
