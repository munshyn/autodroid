<p align="center"><img src="docs/icon.svg" width="120" alt="Autodroid icon"></p>

<h1 align="center">Autodroid</h1>

<p align="center">YouTube, YouTube Music with lyrics, and other websites on your Android Auto screen.</p>

<p align="center">
  <a href="https://github.com/munshyn/autodroid/releases/latest/download/Autodroid.apk"><b>⬇ Download the latest APK</b></a> (3 MB)
  &nbsp;·&nbsp; <a href="#installing">How to install it</a>
  &nbsp;·&nbsp; <a href="https://github.com/munshyn/autodroid/releases">All versions</a>
</p>

<p align="center"><a href="https://github.com/munshyn/autodroid/actions/workflows/ci.yml"><img src="https://github.com/munshyn/autodroid/actions/workflows/ci.yml/badge.svg" alt="CI"></a></p>

![A video on the car screen](docs/screens/car-video.jpg)

> [!WARNING]
> Video keeps playing while the car moves. It is meant for passengers: a driver watching video is dangerous and may be
> illegal. To hide the picture while moving, turn on **Sound only on the move** in the settings, under General.

## On the car screen

| YouTube Music with lyrics | Any website |
|---|---|
| ![Lyrics beside the cover](docs/screens/car-lyrics.jpg) | ![Vimeo on the car screen](docs/screens/car-website.jpg) |

- **YouTube**, with your subscriptions, history and playlists if you sign in once on the phone. Ads are blocked and
  sponsor segments skipped.
- **YouTube Music**: an open song shows its lyrics moving along beside the cover and the buttons, in the cover's
  colours. While you look through the lists or search, the song plays on as a round cover in the corner; tap it to go
  back. One button switches between the song and its video, in the car and in the phone's player. If the timing is
  missing, Autodroid looks it up, which sends the song and artist name to lrclib.net; **Look up missing lyric times** in
  the settings turns that off.
- **Other websites**: choose one under **Websites** in the phone app, or share a page from your browser. The site's own
  full screen button makes a video fill the car screen. Most ads are blocked. Films with copy protection, such as
  Netflix or Astro Go, are not supported.
- **The phone as a trackpad** for the website in the car: slide to move the pointer, tap to click, scroll with two
  fingers, hold and slide to drag. A text box on the page brings up the phone's keyboard; touched on the car screen, it
  brings up the car's. Back, Home and Refresh are below the pad.
- **Your own photos and videos**, shared from the phone's gallery (up to 2 GB each).
- **Downloads** for places without a signal.
- **Buttons**: Home, Search, the player's options and More open as short lists. More has the settings, the same as on the
  phone.
- **Controls**: tap twice to skip 10 seconds, drag sideways to wind, or use the steering wheel's buttons.

### Beside Google Maps

- **The split-screen button opens Google Maps at once**, and its next turn shows over Autodroid as well.
- **Songs go on** when you open Google Maps. Android Auto's media card then shows the line being sung
  over the next one.
- **Videos are full screen only.** They pause in the split screen or behind another app, and go on when Autodroid is
  full screen again. A video or website that you choose on the phone meanwhile waits: tap the media card to open it.

## On the phone

| Player | YouTube Music | Trackpad | Settings |
|---|---|---|---|
| ![Player](docs/screens/phone-player.jpg) | ![YouTube Music](docs/screens/phone-music.jpg) | ![Trackpad](docs/screens/phone-trackpad.jpg) | ![Settings](docs/screens/phone-settings.jpg) |

Tap a video or a song and it plays in the car; the bar above the tabs controls it, and opens the full player. From any
other app, use **Share › Autodroid**. What you choose before Autodroid is open on the car screen waits until it is; songs
play at once.

With the car connected, a site that you choose under **Websites** opens there, and the phone turns into its trackpad.
Without a car it opens on the phone: log in there, and the car is logged in too. The star keeps a site in your list.

The pictures are from an emulator; in the car, Android Auto adds its own bar and buttons.

## Installing

Android Auto only shows apps that the phone has on record as installed from the Play Store. Autodroid isn't in the Play
Store, so [KingInstaller](https://github.com/fcaronte/KingInstaller), a free app by someone else, has to install it.
**Opening the APK the normal way isn't enough**: the car then shows no Autodroid, or just a media player without a picture.

### 1. Get both files on the phone

1. Download [KingInstaller](https://github.com/fcaronte/KingInstaller/releases/latest) and install it normally.
2. Download [Autodroid.apk](https://github.com/munshyn/autodroid/releases/latest/download/Autodroid.apk), but **don't open it**.

If a download stops at 99%, the browser is usually waiting for you: open its downloads list and choose **Keep** or
**Download anyway**.

### 2. Install Autodroid with KingInstaller

1. Open KingInstaller and leave **all its switches off**.
2. Pick `Autodroid.apk` and tap **Install**.
3. Confirm with **Install** or **Update** on the phone's own screen. If the phone offers another app store, decline.

### 3. Check it

Look up Autodroid in KingInstaller's app checker:

| Field | Must say |
|---|---|
| Installed by | Play Store (`com.android.vending`) |
| Requested by | the phone's package installer, **not** `com.android.shell` |

If both are right, go to step 5.

### 4. If the check fails: the Shizuku method

Shizuku gives KingInstaller the rights it needs, without root. **Not for Samsung phones**: according to KingInstaller only
the normal method above works there.

1. Install [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next/releases), which KingInstaller recommends.
2. In the phone's settings, tap the build number seven times to get **Developer options**, and turn on **Wireless
   debugging** there. It needs Wi-Fi.
3. In Shizuku, choose to start by wireless debugging, pair with the code the phone shows, and tap **Start**.
4. In KingInstaller, turn on **Shizuku Trick**, allow what it asks, and install `Autodroid.apk` again.
5. Repeat the check in step 3.

Xiaomi, Redmi and POCO phones also need **Install via USB** and **USB debugging (Security settings)** in the developer
options. KingInstaller has a root method too; rooting a phone just for this isn't worth the risk.

### 5. Show it in the car

1. In the phone's Android Auto settings, open **Customise launcher** and tick Autodroid.
2. Connect to the car and open **Autodroid** from its app list, not from the media card.

### Updating

Autodroid tells you when there is a new version. **Install every update with KingInstaller too**, the same way as the
first time. Don't uninstall the old version, and you stay signed in.

### Something wrong?

| What you see | What to do |
|---|---|
| Autodroid is missing in the car, or there is only a media list without a picture | Install it again with KingInstaller and check it (steps 2 to 4). Then force-stop Android Auto on the phone and reconnect. |
| Still missing | In Android Auto's settings, tap **Version** until the developer settings open, allow **Unknown sources** there and restart the phone. |
| A video won't play beside Google Maps | That is on purpose: videos are full screen only. Songs do play. |
| Beside Google Maps the media card shows YouTube Music instead of Autodroid | Untick **YouTube Music** in Android Auto's **Customise launcher**. |
| The card shows a song's name but no lyrics | The song has no timed lyrics. Check that **Look up missing lyric times** is on in the settings, under YouTube Music. |
| A video on a website doesn't start | Wait until the page has loaded and tap it again. |
| Black screen | Disconnect, force-stop Android Auto on the phone, reconnect. |
| Can't sign in on the car screen | Sign in on the phone; the car uses the same account. |

**Tried on:** Android 14 (Sony Xperia 1 IV) and Android 17 (vivo X300). Other phones may need the other method. A later
Android or Android Auto update can break this.

<details>
<summary>Installing from a Windows PC instead</summary>

This worked on Android 14, but not on Android 17. Turn on **Wireless debugging** on the phone, then:

```powershell
.\install-to-phone.ps1 -Phone <ip>:<port> -Apk .\Autodroid.apk
```

</details>

## Building

You need JDK 17 and the Android SDK.

```shell
./gradlew testReleaseUnitTest assembleDebug
node --test app/src/test/js/*.test.mjs
```

`assembleRelease` signs the APK if there is a `keystore.properties` file with `storeFile`, `storePassword`, `keyAlias` and
`keyPassword`. Never commit it or the key.

GitHub Actions runs the tests and builds the app on every push and pull request. To release a version, raise
`versionCode` and `versionName` in `app/build.gradle.kts`, then push a tag whose message is the release notes:

```shell
git tag -a v3.4.2 -m "What is new"
git push origin v3.4.2
```

That needs the signing key in the repository's secrets, see [release.yml](.github/workflows/release.yml).

## License

[GPL-3.0](LICENSE). Autodroid uses
[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0) for downloads and the Roboto typeface (SIL
Open Font License 1.1).

Ads on websites are blocked with [EasyList and EasyPrivacy](https://easylist.to) (GPL-3.0 or CC BY-SA 3.0),
[uBlock Origin's lists](https://github.com/uBlockOrigin/uAssets) and stand-in scripts (GPL-3.0; the one for Google's video ads
is based on Mozilla's), and [ABPindo](https://github.com/ABPindo/indonesianadblockrules) (GPL-3.0 or CC BY-SA 3.0). `node tools/ad-lists.mjs`
fetches the newest ones into the app.

Not affiliated with Google, YouTube or Android Auto.
