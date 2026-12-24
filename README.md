<p align="center"><img src="docs/icon.svg" width="120" alt="Autodroid icon"></p>

<h1 align="center">Autodroid</h1>

<p align="center">YouTube on your Android Auto screen, with Google Maps still guiding you.</p>

<p align="center"><a href="https://github.com/munshyn/autodroid/raw/main/releases/Autodroid-2.0.0.apk"><b>⬇ Download Autodroid 2.0.0 (APK, 9.5 MB)</b></a></p>

Autodroid 2 is based on [YT Auto](https://github.com/begati/yt-auto) by Evandro Begati. It shows YouTube's mobile
site on the car screen and turns the phone into a remote control.

> [!WARNING]
> Video keeps playing while the car moves. It is meant for passengers: a driver watching video is dangerous and may be
> illegal. To hide the picture while moving, turn on **Audio only while the car is moving** in the phone settings.

## With Google Maps

Android Auto gives the big area of the screen to one navigation app at a time, and Autodroid has to register as one to
draw video. So the map and the video can't both show, but either one can keep the other going:

- **Video on screen, Maps guiding:** Maps' next turn shows over the video, at the top left. Turn on **On-screen
  navigation** in the phone settings and allow notification access. Start the route **on the phone**: Google Maps gives
  no turn information for a route started on the car screen (Waze works either way).
- **Map on screen, YouTube playing:** open Maps and the sound carries on, with play/pause and next on Android Auto's
  media card.

## Features

- Home, search, subscriptions, history and playlists; sign in once on the phone (optional).
- **Share › Autodroid** from the YouTube app plays the video in the car.
- Double tap to skip 10 s, drag sideways to seek; steering wheel buttons work.
- Blocks ads and skips sponsor segments. Downloads videos to watch offline.
- Picture quality, speed, aspect, captions and text size settings.

## Installing

Android Auto only lists the app if the phone recorded it as installed from the Play Store **by the phone's own
installer**. A plain tap on the APK or `adb install` isn't enough, and every update must go the same way.

**From a PC** (works on Android 14), with Wireless debugging on:

```powershell
.\install-to-phone.ps1 -Phone <ip>:<port> -Apk .\Autodroid-2.0.0.apk
```

**On the phone only:** install the APK with [KingInstaller](https://github.com/fcaronte/KingInstaller). Try it with all
methods off first, then its Shizuku method.

Then open Android Auto settings › **Customise launcher** and tick Autodroid. More help: [CAR_SETUP.md](CAR_SETUP.md).

## Building

JDK 17 and the Android SDK. `gradlew.bat testReleaseUnitTest` runs the tests. `gradlew.bat assembleRelease` needs your
own signing key, described in a `keystore.properties` file (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).

## License

[GPL-3.0](LICENSE), as YT Auto (© 2026 Evandro Begati) and
[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), which it uses for downloads. Changes from YT Auto
1.13 (December 2026): name, icon, app ID and signing, a separate settings file, and no check for new YT Auto versions.

Not affiliated with Google, YouTube or Android Auto.
