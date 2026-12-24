<p align="center"><img src="docs/icon.svg" width="120" alt="Autodroid icon"></p>

<h1 align="center">Autodroid</h1>

<p align="center">YouTube and YouTube Music on your Android Auto screen, with Google Maps beside them.</p>

<p align="center"><a href="https://github.com/munshyn/autodroid/raw/main/releases/Autodroid-2.3.1.apk"><b>⬇ Download Autodroid 2.3.1 (APK, 9.9 MB)</b></a></p>

It shows YouTube's mobile site on the car screen and turns the phone into a remote control.

> [!WARNING]
> Video keeps playing while the car moves. It is meant for passengers: a driver watching video is dangerous and may be
> illegal. To hide the picture while moving, turn on **Audio only while the car is moving** in the phone settings.

<p align="center"><img src="docs/screens/car-map-video.png" width="720" alt="Google Maps following the car beside a YouTube video"></p>

## Google Maps beside the video

The map button on the car screen puts Google Maps next to YouTube. It is Google Maps' web page, following the phone's
GPS, because Android Auto can't show the real Maps app next to another navigation app.

- Laid out like Google Maps on Android Auto, for a car only: a full map, **Search**, a trip card with time, distance and
  arrival, **Start**, and **Re-center** after you move the map. It asks for a fresh route every 4 minutes.
- A name several places share ("Petronas") shows a list to pick from.
- **No voice and no turn arrows from this map.** For those, also start the route in the Maps app on the phone: its next
  turn then shows on the map (phone settings › **On-screen navigation**, allow notification access) and it speaks.
- Phone settings: dark, light or satellite; left or right; small, medium or large; traffic on or off.
- A drag goes to the side you tapped last: Android Auto doesn't tell the app where a drag happens.

## YouTube Music with lyrics

**Go to › YouTube Music** on the car screen. While a song plays, its lyrics move along line by line; tap them to get back
to the page. They are YouTube Music's own, asked from `music.youtube.com` (two small requests per song). Some songs only
have plain lyrics there: drag to scroll them, or turn on **Find missing timings on LRCLIB** in the phone settings, which
sends the song and artist name to lrclib.net. YouTube Music shows its own ads unless your account has Premium.

## The phone is the remote

<p align="center"><img src="docs/screens/phone-app.png" width="820" alt="The phone app: remote, player, car map and browse"></p>

- **Remote**: what plays in the car, with seek, previous, play and next, and the car's map: show or hide it, send a
  destination, start, stop and zoom. Tap the song for quality, speed and aspect; tap **Car map** for bigger buttons.
- **Browse**: YouTube or YouTube Music. Tap a video or a song and it plays in the car.
- **Share › Autodroid** from YouTube, YouTube Music or a place in Google Maps.

## Also

- Subscriptions, history and playlists; sign in once on the phone (optional).
- Double tap to skip 10 s, drag sideways to seek; steering wheel buttons work.
- Blocks ads in YouTube videos and skips sponsor segments. Downloads videos to watch offline.
- The sound carries on when you open the full Google Maps app.

## Installing

Android Auto only lists the app if the phone recorded it as installed from the Play Store **by the phone's own
installer**. A plain tap on the APK or `adb install` isn't enough, and every update must go the same way.

**From a PC** (works on Android 14), with Wireless debugging on:

```powershell
.\install-to-phone.ps1 -Phone <ip>:<port> -Apk .\Autodroid-2.3.1.apk
```

**On the phone only:** install the APK with [KingInstaller](https://github.com/fcaronte/KingInstaller). Try it with all
methods off first, then its Shizuku method.

Then open Android Auto settings › **Customise launcher** and tick Autodroid. More help: [CAR_SETUP.md](CAR_SETUP.md).

## Building

JDK 17 and the Android SDK. `gradlew.bat testReleaseUnitTest` runs the tests. `gradlew.bat assembleRelease` needs your
own signing key, described in a `keystore.properties` file (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).

## License

[GPL-3.0](LICENSE). Autodroid contains code from YT Auto 1.13 (© 2026 Evandro Begati, GPL-3.0), changed since December
2026, and uses NewPipeExtractor (GPL-3.0) for downloads and the Barlow typeface (SIL Open Font License 1.1).

Not affiliated with Google, YouTube or Android Auto.
