# Sandesh for iPhone

iOS doesn't let any app read the SMS inbox or replace the Messages app. So on iPhone, Sandesh is a
**message filter**: Apple Messages asks it about each text from a sender who isn't in Contacts, and
Sandesh answers with a folder, using the same rules as the Android app.

| Message | Goes to |
| --- | --- |
| Bank and UPI alerts, orders, bills, recharges | **Transactions**, with the sub-folders Finance, Orders, Reminders, Health, Weather, Carrier, Rewards and Public Services |
| Offers and ads | **Promotions** (Offers, Coupons) |
| One-time codes | **Not sorted** (a setting), so they show where iOS puts unknown senders: the main list, or Unknown Senders if you screen them. iOS fills codes in by itself. |
| Scams (fake KYC, electricity cut, prizes, loan apps) | **Junk** |
| Anything else, such as texts from people | Left to iOS |

The app itself shows how to switch the filter on, lets you paste a message to see where it goes
(**Try it**), and has settings plus per-sender choices ("always put this sender in Promotions").
A choice made from a message that looked like a code also tells Sandesh that sender's "codes"
aren't codes, like moving a chat out of OTPs on Android.

**Privacy:** sorting runs on the phone. The filter never defers to a server, has no network code
and keeps nothing. CI fails if network APIs appear under `ios/`.

What iPhone doesn't allow: showing messages inside Sandesh, the finance tab, a Copy button in
notifications, sending SMS, or sorting texts from saved contacts.

## Layout

| Folder | What's in it |
| --- | --- |
| `SandeshKit/` | Swift package with the rules: sender parsing, OTP detection, sorting, scam checks, folder choice. A port of the Android `core/` module, with its tests. |
| `SandeshFilter/` | The message filter extension (IdentityLookup). |
| `Sandesh/` | The SwiftUI app: Set up, Try it, Settings. |
| `project.yml` | The Xcode project, described for [XcodeGen](https://github.com/yonaskolb/XcodeGen). |

## Build

- Rules only, on a Mac or Linux: `cd ios/SandeshKit && swift test`
- The app (needs Xcode 16 or newer):
  ```sh
  brew install xcodegen
  cd ios && xcodegen && open Sandesh.xcodeproj
  ```
  Pick the **Sandesh** scheme and an iPhone simulator, then Run.

The simulator can't receive SMS, so the filter itself can only be tried on a real iPhone. That needs
an Apple developer account: choose your team under *Signing & Capabilities* for both the
**Sandesh** and **SandeshFilter** targets (or set `DEVELOPMENT_TEAM` in `project.yml`). Both
targets share the App Group `group.app.sandesh.ios` so the filter can read your settings. If
signing complains about the App Group, change it in both `.entitlements` files and in
`SettingsStorage.appGroup`.

Then on the iPhone: **iOS 26:** Messages › Filters › Manage Filtering › Text Message Filter ›
turn on Sandesh. **iOS 16–18:** Settings › (Apps ›) Messages › Unknown & Spam › SMS Filtering ›
Sandesh.

Every change under `ios/` runs the **iOS** workflow: the rule tests on Linux, then a
simulator build on macOS. Run it by hand (*Actions › iOS › Run workflow*) to also get simulator
screenshots of each tab.

Both apps also run the shared cases in [`test-vectors/sorting.tsv`](../test-vectors/sorting.tsv),
so a rule changed on one side has to keep working on the other. Android-only senders (RCS business
chats) aren't ported: the iPhone filter only sees SMS senders.
