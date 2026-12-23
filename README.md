# AnyCraft by Tech Devourer (Android app)

The phone screen for the AnyCraft controller. Plug the controller into an Android phone with a USB-C OTG
cable and the app opens and connects by itself. There is no Wi-Fi to join and no web page to open.

- Live video and sound from the craft, with signal, link, frame rate and SD card status
- Drag on the picture to aim the camera, double tap to put it back to the middle
- A button for every SWITCH and HOLD channel, and a slider for every SLIDER channel
- REC and PHOTO, saved on the SD card in the craft
- Speed, GPS satellites, and the direction the craft points
- MAP: the craft, your own position, the distance and direction between them, and a button that opens walking
  directions in Google Maps. The craft's last position is kept on the phone, so you can look for a lost craft
  even without the controller.
- SETUP: presets, all 12 channels, radio band (2.4 GHz / 5 GHz / AUTO), camera, joystick, compass and ESC
  calibration

The joystick on the controller does the driving, with or without the phone. All settings are stored in the
controller or on the craft, so another phone shows the same setup.

The map is free: it comes from OpenFreeMap, which uses OpenStreetMap data and needs no account or key. It needs
mobile data. Everything else works without internet. What the app does with data is in [PRIVACY.md](PRIVACY.md).

You need Android 8 or newer and a phone that supports USB OTG. The controller has to run the AnyCraftTX
sketch that speaks USB protocol version 2 (12 channels, GPS and compass). With an older sketch the app says
that the controller needs an update. iPhones cannot run this app.

## Put it on GitHub (once)

1. Open <https://github.com/new>, name the repository `anycraft-app`, choose **Public**, and press **Create
   repository**. Public means that anyone can download the app and also read its code. Your signing key stays secret.
2. Put this folder in it. Either way works:

   **In the browser**: press **uploading an existing file** and drag in everything *inside* this folder. The
   `.github` folder must go in too, because it holds the build. Some computers hide folders that start with a
   dot (Mac: press Cmd+Shift+.). Then press **Commit changes**.

   **With Git on a PC**, inside this folder:

   ```
   git init -b main
   git add .
   git commit -m "AnyCraft app"
   git remote add origin https://github.com/techdevourer/anycraft-app.git
   git push -u origin main
   ```

## Make your signing key (once)

Android installs an update only if it is signed with the same key as the installed app. This is what keeps other
people from publishing a fake AnyCraft update.

1. Open `tools/make-signing-key.html` on your PC (double-click it) and press **MAKE MY KEY**. The page works
   without internet and sends nothing.
2. It downloads `AnyCraft-signing-key-KEEP-PRIVATE.txt`. Keep two copies in safe places, such as a USB stick and a
   password manager. If you lose it, people have to uninstall the app before they can install your next version.
3. Follow the page to add the two secrets `SIGNING_KEY` and `SIGNING_PASSWORD` to the repository.

## Publish a version

1. On GitHub, open **Actions**, **Release**, **Run workflow**.
2. Type the version number, for example `2.1`, and what is new. Press **Run workflow**.
3. After a few minutes it is published. People who have the app see the new version inside it, and press **UPDATE**.

The release stops with an explanation if the number is not higher than the last one, or if the key is not the one
that signed the last release.

## Put it on your website (once)

Link your download button to this address. It always gives the newest version, so the website never needs a change:

```
https://github.com/techdevourer/anycraft-app/releases/latest/download/AnyCraft.apk
```

Link the privacy note too: `https://github.com/techdevourer/anycraft-app/blob/main/PRIVACY.md`

**Google's developer registration.** Google is starting to block apps from developers who are not registered. Since
30 September 2026 this applies in Brazil, Indonesia, Singapore and Thailand, and it goes worldwide in 2027. For a
public download, register once at <https://android.google.com/developerconsole> with a **full distribution**
account (25 US dollars, once). The free account allows only 50 devices. Register the package name
`com.techdevourer.anycraft` with the fingerprint that the key page and every release show.
More: <https://developer.android.com/developer-verification>

## Test builds

Every change you upload also builds **AnyCraft Test** (Actions, **Test build**, download **AnyCraft-test**). It is a
separate app next to the released one, so you can try a change before you publish it.

## First start

1. Flash the controller with the AnyCraftTX sketch.
2. Connect the phone to the controller's port marked **USB** (not the one marked UART). The phone powers it.
3. Android asks whether to open AnyCraft. Tick **always**, so it opens by itself from then on.
4. Press **MAP**, then **ME**, and allow the location, so the map can show how far away the craft is.
5. Outside, open **SETUP**, **COMPASS** and calibrate the compass once.

If nothing happens in step 2, turn on OTG in the phone's settings (some phones switch it off), and make sure the cable
carries data, not only power.

## For developers

- `./gradlew testDebugUnitTest` tests the USB protocol against a simulated controller.
- `./gradlew assembleDebug` builds `app/build/outputs/apk/debug/app-debug.apk`.
- `proto/` is the wire format, `Session.kt` the conversation with the controller, `usb/` the USB port,
  `map/` the map tiles and positions, `ui/` the screens. The protocol document is `USB_PROTOCOL.md`.
- The map is painted on the phone from vector tiles (`map/`). The server is set in `gradle.properties`. Every
  release passes it on to all installed apps, so the map can move to another server without an app update.
- `tools/release.sh` is what the Release workflow runs.
- The app never changes the DTR or RTS lines, because on the ESP32-C5 they reset the chip.
- `keys/debug.keystore` is a normal debug key with the standard password. It signs only the test builds.
