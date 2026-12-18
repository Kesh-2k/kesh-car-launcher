# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Changed
- **Targets Android 16 (API 36)** (was API 30), built with AGP 8.13 / Gradle 8.14.3. Google Play Protect blocks
  installing apps that target old Android versions on recent devices ("App de risco bloqueado"); this build installs
  normally. Tested on a Galaxy Tab A9 (SM-X115) running Android 16.

### Fixed
- **Bluetooth tile on Android 12+**: reading connected device names needs `BLUETOOTH_CONNECT`, without it the
  profile callback threw a `SecurityException` on the main thread. The permission is now declared and asked together
  with location, and the lookup no longer crashes if it is denied.
- **Back button on Android 16**: predictive back stops calling `onBackPressed()` for apps targeting API 36; opted out
  so Back still closes the app drawer and the area picker.
- **Landscape on large screens**: Android 16 ignores the orientation lock on tablets (sw ≥ 600 dp) unless the app
  opts out; it now does.
- **Autochips power-on receiver**: Android 14+ requires context-registered receivers for non-system broadcasts to be
  marked exported, otherwise `registerReceiver` throws.

## [1.2.0] - 2026-11-28

### Changed
- **The map gets more of the screen**: the music panel no longer has a fixed 470 dp width. It now takes at most 25 %
  of the screen width (on a 1600×720 unit at hdpi it used to take more than half), and the quick tiles, artwork and
  buttons shrink to fit short screens, so play/pause, previous and next always stay visible.

### Added
- **Music panel size** in Settings: Auto, Medium, Small or Hidden (map only).

## [1.1.1] - 2026-11-28

### Fixed
- **Bluetooth music**: head units' own Bluetooth player usually publishes no media session, so the card showed
  "Nothing playing" and the buttons did nothing. Now, while Bluetooth audio is active, the card says
  "Bluetooth audio" and play/pause, previous and next send the system media keys (the same path as the steering-wheel
  buttons), which controls the phone through AVRCP.

## [1.1.0] - 2026-11-22

### Added
- **Settings** (cog button on the map): units, offline maps, map server and offline street file in one place.
- **km/h or mph**: speed bubble, trip distance, top speed and total distance follow the chosen unit (km or miles).
- **Offline maps**: choose an area — move/zoom the map until it fits the frame, or search a city — pick the detail
  level and download it. Saved areas work without internet, are never trimmed like the normal tile cache and can be
  shown or deleted in Settings. Downloads from the default OpenStreetMap servers respect their usage policy
  (at most 250 tiles at zoom 13+ per area).
- **Custom map server** (raster `{z}/{x}/{y}` URL) for bigger offline areas or another map style.

## [1.0.1] - 2026-11-22

- Gradle wrapper and F-Droid/fastlane store metadata (texts, icon, screenshots in English and Portuguese).
- CI builds with the wrapper.

## [1.0.0] - 2026-11-22

First public release.

### Added
- Home screen built for landscape head units (1280×720): sidebar with clock, date and six app shortcuts, a live
  OpenStreetMap map in the middle and quick tiles + now-playing card on the right.
- Map that follows the GPS with heading-up rotation, speed bubble, "re-center" button and automatic night mode
  (18:00–06:00); the last position is remembered so the map shows up instantly when the car starts.
- Current street and city name: offline from an optional `streets.bin` (build it with `tools/build-streets.py`,
  import it by long-pressing the street bar), otherwise online through the system geocoder or Nominatim (rate limited).
- Now-playing card for any app that publishes a MediaSession (Spotify, YouTube Music, radio apps...), with
  artwork, progress and controls; remembers the last track and can resume it when the car starts.
- Quick tiles for Wi-Fi, Bluetooth (connected device) and weather from Open-Meteo.
- "My car" page (swipe the map sideways): car name, details and photo of your choice (a generic illustration by
  default) plus GPS trip stats — distance, driving time, top speed and total distance.
- Shortcut picker (long-press a sidebar icon) and full app drawer.
- Smart default shortcuts: Waze, Google Maps, YouTube, Spotify, plus the head unit's own radio and phone apps when
  they exist (Jancar, FYT/SYU, MTCD) and the stock dialer otherwise.
- Comes back to the front by itself on Autochips/Jancar units after power-on.
- Asks for location on first start; the music card links to the notification access screen until it is granted.
- English and Brazilian Portuguese translations.
