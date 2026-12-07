# AhojToon

Child-friendly video browser for a **Samsung Galaxy Tab 10.1 (GT-P7500)** running **Android 4.0.4 (API 15)**. The tablet opens cartoon folders and files stored on a home **QNAP TS-233** NAS. There is no login screen: the child only taps big folders and play buttons.

The runtime app is a small **native Java** APK (`com.ahojtoon`), not React Native. React Native 0.55 leftovers remain in the repo from an earlier experiment; they are unused at runtime. The GT-P7500 has a Tegra 2 SoC and 1 GB RAM, so a JS runtime would be the wrong stack.

## What it does

- Connects to the NAS File Station HTTP API.
- Lists shares, folders, and video files on a large-tile grid sized for a 10.1" tablet.
- Lets the child walk into folders, go back, and jump home.
- Plays the selected video fullscreen with large play/pause, ±15 s skip, and a seek bar.
- Auto-plays the next video in the same folder.
- Remembers the last eight watched titles on the root screen.
- Switches UI language with five large buttons: Russian, Ukrainian, Slovak, German, English. The choice is saved.

Non-video files, recycle bins, snapshot folders, and hidden names are hidden so the child does not get lost in photos or firmware dumps.

## Languages

Buttons under the header: **RU / УК / SK / DE / EN**.

| Code | Language | Resource folder |
| --- | --- | --- |
| `ru` | Russian | `values-ru/` |
| `uk` | Ukrainian | `values-uk/` |
| `sk` | Slovak | `values-sk/` |
| `de` | German | `values-de/` |
| `en` | English | `values/` (default) |

First launch follows the tablet locale if it is one of those five, otherwise Russian. NAS folder and file names stay as stored on the QNAP.

## Target hardware

| Item | Value |
| --- | --- |
| Device | Samsung GT-P7500 (Galaxy Tab 10.1) |
| OS | Android 4.0.4 Ice Cream Sandwich |
| API | `minSdkVersion 15`, `targetSdkVersion 15` |
| Display | 10.1", 1280×800, typically landscape |
| CPU / decode | NVIDIA Tegra 2 hardware decoder |
| Package | `com.ahojtoon` |
| Version | 1.0 |

Reliable playback on this SoC is **H.264 in MP4** (Baseline / limited Main). MKV, HEVC/H.265, and AC-3 audio usually fail on the stock `VideoView`. If a file cannot be decoded, the player shows a short “this tablet cannot play this cartoon” toast.

Supported listing extensions (playback still depends on the decoder):

`mp4`, `m4v`, `3gp`, `3gpp`, `mov`, `avi`, `mkv`, `mpg`, `mpeg`, `wmv`, `asf`, `flv`, `ts`, `m2ts`, `mts`, `webm`, `vob`

## NAS connection

Home box: **QNAP TS-233** (`TS-233-NAS`), File Station on port **8080**.

The app tries endpoints in order and keeps the first one that returns a session id (`sid`):

1. `http://192.168.0.213:8080` — LAN, 2.5 s connect timeout  
2. `http://nas.oieea.com:8080` — public hostname, if the tablet is off the home LAN  
3. `https://nas.oieea.com` — last resort

LAN is preferred. Remote HTTP `:8080` is the practical WAN path: Ice Cream Sandwich often cannot complete a modern TLS 1.2 handshake to Cloudflare-fronted HTTPS.

Auth uses QTS `cgi-bin/authLogin.cgi` with QNAP `ezEncode` password encoding. Browsing uses File Station `utilRequest.cgi` (`get_tree`, `get_list`, `download`). Video bytes are pulled through a tiny **localhost HTTP proxy** (`LocalStreamProxy`) so ICS `MediaPlayer` sees a `.mp4` URL and can send HTTP Range requests. Direct CGI download URLs are unreliable on this OS.

## Child UI

Icon-first layout, copy follows the selected language:

- Orange header with **AhojToon**, current folder name, huge back (`‹`) and home (`⌂`) buttons.
- Language row under the header: **RU / УК / SK / DE / EN**. The active language is the white pill; the choice is stored in `SharedPreferences` (`ahojtoon` / `lang`) and applied without restarting the activity.
- Colored rounded tiles: folders vs cartoons (labels like FOLDER / CARTOON are translated). Each cartoon shows a frame from that file — the NAS preview when it is unique, otherwise a shot grabbed from the video itself.
- “Watched recently” row on the root screen.
- Friendly empty / error states and a large Retry control.
- Player is landscape, fullscreen, tap-to-show oversized controls, auto-hide after four seconds. Toasts use the current language.

No settings screen, no password prompt, no file-type clutter.

## Credentials

Login and password are **not** committed.

```
cp nas.properties.example nas.properties
# edit nas.properties:
#   user=...
#   password=...
```

`nas.properties` is in `.gitignore`. Gradle reads it at build time and injects `BuildConfig.NAS_USER` / `BuildConfig.NAS_PASSWORD`. Building without that file produces empty credentials and login will fail.

Do not put the NAS account in git, screenshots, or chat logs if you can avoid it.

## Build

Requirements:

- JDK **8** (`JAVA_HOME` pointing at it)
- Android SDK with **build-tools 27.0.3** and platform **27** (compile) / API 15 device
- Gradle wrapper **4.4** (already in `android/`)
- Android Gradle Plugin **3.1.4**

```bash
export JAVA_HOME=/usr/lib/jvm/java-8-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
cd android
./gradlew assembleDebug
```

APK:

```
android/app/build/outputs/apk/debug/app-debug.apk
```

A copy may also be placed at the repo root as `AhojToon.apk`.

## Install on the tablet

Enable **Settings → Security → Unknown sources**, then either:

```bash
adb install -r AhojToon.apk
```

or copy the APK onto the tablet and open it.

The tablet must reach either `192.168.0.213:8080` (home Wi-Fi) or `nas.oieea.com:8080` (elsewhere). Two-factor auth on the QNAP account is not supported in-app.

## Project layout

```
nas.properties              # local secrets, gitignored
nas.properties.example      # template
android/app/src/main/java/com/ahojtoon/
  MainActivity.java         # folder grid, recents, language switcher
  ThumbLoader.java          # one frame per video on the tiles and recents
  LocaleHelper.java         # ru/uk/sk/de/en, persisted locale
  QnapClient.java           # File Station client + host fallback
  PlayerActivity.java       # VideoView player
  LocalStreamProxy.java     # 127.0.0.1 Range proxy for ICS
android/app/src/main/res/
  values/strings.xml        # English (default)
  values-ru/strings.xml     # Russian
  values-uk/strings.xml     # Ukrainian
  values-sk/strings.xml     # Slovak
  values-de/strings.xml     # German
  layout/                   # browse + player
  drawable/                 # buttons, lang pills
  mipmap-*/                 # launcher icon
```

Gradle (`android/app/build.gradle`) loads `nas.properties` and writes BuildConfig fields. No Google Play services, no AndroidX, no AppCompat: Holo themes only, so ICS stays happy.

## Playback notes for this tablet

- Prefer **H.264 + AAC in `.mp4`**, 720p is safer than 1080p High Profile.
- Re-encode MKV / HEVC libraries if they must play on this device.
- WAN streaming through `nas.oieea.com` is limited by uplink and any reverse-proxy timeouts; LAN is the intended path at home.

## License / use

Home / family use on a single tablet talking to a private NAS. Not published to Play Store.
