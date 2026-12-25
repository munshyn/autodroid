# Autodroid in the car

1. **Back up the signing key:** `autodroid-release.jks` and `keystore.properties`. Without them, updates can't install
   over the current app.
2. Connect the phone and open **Autodroid** from the car's app list (not from the media card).
3. For Maps' turns over the video: phone › Autodroid › Settings › **On-screen navigation**, allow notification access,
   and start the route on the phone.

| What you see | What to do |
|---|---|
| Autodroid missing, or only an audio player with no video | It wasn't installed as from the Play Store. Reinstall with `install-to-phone.ps1` or KingInstaller, then check Android Auto settings › Customise launcher. |
| A strip on the phone saying to reinstall with KingInstaller | Same cause, same fix. |
| No turn over the video | Notification access is off, or the route was started on the car screen (Google Maps only). |
| Black screen | Disconnect, force-stop Android Auto on the phone, reconnect. |
| Can't sign in on the car | Sign in on the phone; the car uses the same account. |

**Android 17:** the PC script doesn't work on the vivo X300 tested in November 2026. The phone's installer drops the
Play Store mark even when adb asks.
