# Carlink for Android 8.1 head units

Wireless/wired **CarPlay** and **Android Auto** on older Android head units, using a
**Carlinkit CPC200-CCPA** USB adapter.

This is a fork of the native Kotlin **Carlink** app by [lvalen91](https://github.com/lvalen91),
released under the [Unlicense](LICENSE.txt). The original app targets GM AAOS radios on
Android 10+; this fork makes it run on **Android 8.1 (API 27)** aftermarket head units and adds
a few features. All credit for the original work goes to the original author.

## What is different in this fork

- **Android 8.1 support** (minSdk 27). USB writes are split into 16 KB chunks — on Android 8
  a single bulk transfer cannot send more, which made the adapter reset.
- **3 UI languages**: English, Türkçe, Azərbaycan (App Control → Language). Switches instantly.
- **In-app log viewer** (Logs → View live logs): filter by level (errors, warnings, info, debug)
  and category (connection, video, audio, navigation, app), search, pause. Saved log files can
  be opened in the same viewer.
- **Adapter WiFi/Bluetooth name** can be changed (Box Configuration → Misc).
- **Dashboard** shows the phone connection name, the connected adapter and the live status.
- **In-app updates**: checks this repository's releases once a day and on demand, then downloads
  and opens the installer (App Control → Check for updates).
- **Open automatically** (App Control, off by default) at head unit start and when the adapter
  connects, without covering an open reverse camera.
- **Night mode** by schedule for head units without a headlight signal.
- The patched `ARMiPhoneIAP2` adapter binary is **not** pushed to the adapter any more
  (factory firmware is used). The Android Auto GPS fix script is kept.
- Package name `az.carlink`, own version numbers.

Full list of changes and removed files: [release notes](release-notes/).

## Tested hardware

- Head unit: Android **8.1 (API 27)**, Spreadtrum SC7731E, 1024x600 (shows "Android 15" in
  its settings, but runs 8.1).
- Adapter: Carlinkit **CPC200-CCPA** (USB `1314:1521`).
- Phone: iPhone, wireless CarPlay.

Other hardware is untested.

## Build

Requirements: JDK 21 and the Android SDK (platform 37, build-tools 37).

```sh
echo "sdk.dir=/path/to/android/sdk" > local.properties
./gradlew assembleSideloadRelease -x ktlintCheck -x detekt
```

`./scripts/build-release.sh` builds the APK and copies it to `dist/carlink-android8-v<version>.apk`.
Without a release keystore the build is signed with the debug key.

To sign with the release key locally, keep the signing values in a `keystore.properties` file
outside the repo (path in `CARLINK_KEYS`) and run `./scripts/build-release.sh`.

## Releases

Pushing a version tag (for example `git tag v1.0.0 && git push origin v1.0.0`) builds a signed
APK on GitHub Actions and attaches it to a GitHub Release as `carlink-android8-v<version>.apk`.
The release text comes from `release-notes/<tag>.md`. The workflow needs four repository
secrets: `CARLINK_KEYSTORE_BASE64`, `CARLINK_KEYSTORE_PASSWORD`, `CARLINK_KEY_ALIAS`,
`CARLINK_KEY_PASSWORD`.

## Install on the head unit

Copy the APK to the head unit (USB stick, or serve it over WiFi with
`python3 -m http.server 8000` and open `http://<computer-ip>:8000` in the head unit's browser)
and install it. If an older Carlink (`zeno.carlink`) is installed, remove it first — this fork
uses a different package name.

## Screenshots

To do: screenshots from the real head unit will be added here.

## Credits

- Original native Carlink app: [lvalen91](https://github.com/lvalen91)
  - [carlink_flutter](https://github.com/lvalen91/carlink_flutter) — the original Flutter app
  - [CPC200-CCPA_resources](https://github.com/lvalen91/CPC200-CCPA_resources) — adapter firmware
    and reverse-engineering work
  - [gminfo_resources](https://github.com/lvalen91/gminfo_resources) — GM head-unit reference
  - [XDA Forums thread](https://xdaforums.com/t/carlink.4774308/)
- Projects credited by the original author:
  - [carplay by abuharsky](https://github.com/abuharsky/carplay) — original Android implementation
  - [node-CarPlay by rhysmorgan134](https://github.com/rhysmorgan134/node-CarPlay) — protocol reverse engineering
  - [LIVI by f-io](https://github.com/f-io/LIVI) — Linux (Raspberry Pi) and macOS implementation
  - [pycarplay by electric-monk](https://github.com/electric-monk/pycarplay) — Python implementation

## License

[Unlicense](LICENSE.txt) — public domain, same as the original.
