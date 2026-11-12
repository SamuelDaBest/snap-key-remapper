# Snap Key Remapper

Separate click, double-click and hold actions for the Snap Key on ColorOS phones. Built and tested on a OnePlus 15 with ColorOS 17.

**[Download the latest version (SnapKey.apk)](https://github.com/SamuelDaBest/snap-key-remapper/releases/latest/download/SnapKey.apk)** · [All releases and what changed](https://github.com/SamuelDaBest/snap-key-remapper/releases)

## Install

1. Install [Shizuku](https://shizuku.rikka.app/) and start it.
2. Open the download link above on your phone and install `SnapKey.apk`. Android will ask you to allow installing from your browser the first time.
3. Open **Snap Key Remapper** and tap **Allow** when Shizuku asks.
4. Pick an action for click, double click and hold.

## Update

Download the latest version from the link above and install it over the old one. Your settings are kept.

To get updates automatically instead, install [Obtainium](https://github.com/ImranR98/Obtainium), tap **Add app** and paste `https://github.com/SamuelDaBest/snap-key-remapper`.

## How it works

ColorOS takes the Snap Key before any app can see it, so normal key-remapping apps never get it. This app reads the key directly from the phone's input device, which needs the shell access that Shizuku provides. It takes the key over exclusively, so the system's own Snap Key function stops running, and works out click, double click and hold itself.

If Shizuku stops (for example after a restart, until it is started again), the key goes back to its stock behavior.

## Actions

Open an app or a link, flashlight, camera (opens over the lock screen without unlocking), screenshot, media play/pause/next/previous, ring → vibrate → silent, Do Not Disturb, notifications, quick settings, assistant, home, back, recent apps, screen off, the original Snap Key tap or hold function, or any shell command.

## If a press is misread

The phone keeps a short log of every key press and how it was read. With the phone connected to a computer:

```
adb shell cat /data/local/tmp/snapremap/events.log
```

## Making a release

1. Change the code.
2. In `app/build.gradle`, raise `versionCode` by one and set a new `versionName`.
3. Add a section for that version at the top of `CHANGELOG.md`; it becomes the release notes.
4. Push to `main`. GitHub Actions builds the signed APK and publishes the release.

Signing uses the repository secrets `SNAPKEY_KEYSTORE_BASE64`, `SNAPKEY_KEYSTORE_PASSWORD`, `SNAPKEY_KEY_ALIAS` and `SNAPKEY_KEY_PASSWORD`. Every release must be signed with the same key, or Android refuses to install it over the previous version.

To build locally you need JDK 21 and the Android SDK: `./gradlew assembleRelease`. Without the signing variables set, the APK is signed with the debug key.
