# Sandesh

A private SMS organizer for Android. Sandesh sorts your SMS into **Personal**, **Transactions**, **OTPs** and **Promotions**, shows OTPs in the notification bar with a **Copy** button, and (coming next) builds a finance view from bank and UPI messages.

**Privacy:** everything happens on the phone. The app has no internet permission, so it cannot send your messages anywhere. CI fails the build if that ever changes.

## How it works

- Sandesh is a *companion* app: Google Messages (or any SMS app) still sends and receives texts. Sandesh reads the inbox and listens for new SMS.
- Sorting uses Indian DLT sender headers (`AX-HDFCBK-S`) and their TRAI suffixes: `-P` promotional, `-S` service, `-T` transactional, `-G` government, plus simple word rules for older headers.
- Play Store doesn't allow SMS-reading apps unless they are the default SMS app, so Sandesh is installed directly from the APK.

## Project layout

| Folder | What's in it |
| --- | --- |
| `core/` | Plain Kotlin: sender parsing, OTP extraction, classification. Unit-tested, no Android needed. |
| `app/` | The Android app (Jetpack Compose UI, inbox reader, OTP notification). |

## Build

- Logic tests anywhere with Java 17+: `./gradlew -PcoreOnly :core:test`
- APK (needs the Android SDK, or let GitHub Actions build it): `./gradlew :app:assembleDebug`

Every push to `main` builds `sandesh-debug-apk` in the GitHub Actions tab.

## Install on a phone

1. Download `app-debug.apk` from the latest Actions run and copy it to the phone.
2. Open it and allow "Install unknown apps" for your file manager when asked.
3. Open Sandesh and tap **Allow access to SMS**.
4. On Android 13+, if the SMS permission is greyed out, open *Settings → Apps → Sandesh → ⋮ → Allow restricted settings*, then try again.
