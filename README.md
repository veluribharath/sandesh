# Sandesh

A private SMS app for Android that replaces Google Messages. Sandesh sorts your SMS into **Personal**, **Bank**, **OTPs** and **Deals**, shows OTPs in the notification bar with a **Copy** button, and builds a monthly finance view (spent, received, balances) from bank and UPI messages.

**Privacy:** everything happens on the phone. The app has no internet permission, so it cannot send your messages anywhere. CI fails the build if that ever changes.

## How it works

- Sandesh is a full **default SMS app**: it receives and saves every SMS, sends SMS (with sent/delivered ticks and dual-SIM choice), handles "send SMS" links from other apps and quick replies to calls.
- Messages live in Android's shared SMS database, so switching back to Google Messages loses nothing.
- RCS chat features (typing dots, read receipts) are only available to Google Messages; chats fall back to SMS.
- MMS (photos, group texts) goes through Android's built-in MMS service over mobile data, so Sandesh still has no internet permission. Mobile data must be on to send or receive MMS, as with any SMS app. Photos are shrunk to fit carrier size limits.
- Sorting uses Indian DLT sender headers (`AX-HDFCBK-S`) and their TRAI suffixes: `-P` promotional, `-S` service, `-T` transactional, `-G` government, plus simple word rules for older headers.
- For now Sandesh is installed directly from the APK. Default SMS apps are allowed on the Play Store, so a listing is possible later.

## Two editions

| | India | US |
| --- | --- | --- |
| Gradle flavor | `india` | `us` |
| App | Sandesh (`io.github.veluribharath.sandesh`) | Sandesh US (`io.github.veluribharath.sandesh.us`) |
| Tabs | Personal, Bank, OTPs, Deals | Personal, Bank, Codes, Deals |
| Sorting | DLT headers, UPI and bank wording | Short codes, "Reply STOP" and US bank wording |
| Spam | KYC, electricity, prizes, jobs, loans | Tolls, DMV, packages, bank and account alerts, refunds, jobs, loans, home buyers |
| Finance, bill reminders, Upcoming | Yes | No |

Both come from the same code. The US rules are the `Us*` files in `core/`, `Region` says which rules apply, and `Edition` says what the app shows. The US cases are in [`test-vectors/sorting-us.tsv`](test-vectors/sorting-us.tsv). Each edition has its own version number in `app/build.gradle.kts`.

## Project layout

| Folder | What's in it |
| --- | --- |
| `core/` | Plain Kotlin: sender parsing, OTP extraction, classification, bank/UPI transaction parsing, and the MMS binary format (`core/mms`). Unit-tested, no Android needed. |
| `app/` | The Android app: `sms/` send and receive, `data/` SMS database and contacts, `notify/` notifications, `ui/` Compose screens. |
| `ios/` | Sandesh for iPhone: a Swift message filter that sorts unknown senders' texts in Apple Messages with the same rules. See [ios/README.md](ios/README.md). |

## Build

- Logic tests anywhere with Java 17+: `./gradlew -PcoreOnly :core:test`
- APK (needs the Android SDK, or let GitHub Actions build it): `./gradlew :app:assembleIndiaDebug` or `:app:assembleUsDebug`

Every push to `main` builds `sandesh-debug-apk` in the GitHub Actions tab.

## Install on a phone

1. Download `app-india-debug.apk` (or `app-us-release.apk`) from the latest Actions run and copy it to the phone.
2. Open it and allow "Install unknown apps" for your file manager when asked.
3. Open Sandesh and tap **Set as default SMS app**, then allow contacts, phone and notifications.
4. On Android 13+, if the SMS permission is greyed out, open *Settings → Apps → Sandesh → ⋮ → Allow restricted settings*, then try again.
