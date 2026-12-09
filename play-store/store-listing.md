# Google Play Store Submission Kit — Sandesh

Use this guide when filling out Google Play Console for **Sandesh** (`io.github.veluribharath.sandesh`).

> **Before publishing `play-store/site/`:** Replace `YOUR_SUPPORT_EMAIL@gmail.com` in both `play-store/site/privacy.html` and `play-store/site/index.html` with your dedicated support email address.

---

## 1. Account & App Identity

- **Developer / Publisher name:** `Bharath Veluri` *(can be changed to `Veluri Labs` later anytime)*
- **Application ID (permanent once uploaded):** `io.github.veluribharath.sandesh`
- **App Category:** `Communication`
- **Free / Paid:** `Free` (no ads, no in-app purchases)
- **Public Support Email:** *(use your dedicated support/forwarding email, not your personal inbox)*

---

## 2. Main Store Listing Copy

### App Name *(max 30 chars — 20 chars used)*
```
Sandesh: Private SMS
```
*(Or simply `Sandesh` — 7 chars)*

### Short Description *(max 80 chars — 74 chars used)*
```
Private offline SMS app: Personal, Bank, OTPs & Deals—zero internet access
```

### Full Description *(max 4,000 chars)*
```
Sandesh is a fast, private default SMS and MMS app for Android that keeps your inbox calm and organized—without ever connecting to the internet.

Your SMS messages stay strictly on your phone. Sandesh removes the Android INTERNET permission completely, so your chats, OTPs, and bank messages can never be uploaded, tracked, or shared.

ORGANIZED INBOX
• Automatically sorts messages into Personal, Bank, OTPs, and Deals
• Built for Indian DLT sender headers (transactional, service, government, and promotional) as well as regular numbers and older sender formats
• Move any sender to a different tab whenever you want, pin important chats, star messages, or block unwanted senders
• Instant on-device full-text search across your messages

EFFORTLESS OTPS
• Shows incoming OTP codes in the notification bar with a one-tap Copy button
• Keeps OTP clutter out of your personal conversations
• Optional automatic cleanup of old OTP messages

PRIVATE FINANCE & REMINDERS (100% ON-DEVICE)
• Summarizes monthly spent, received, and account balances from your bank and UPI SMS locally on your phone
• Optional fingerprint / PIN lock before showing balances, with screenshot protection while balances are visible
• Tracks upcoming bills and travel bookings with local reminders

COMPLETE DEFAULT SMS & MMS APP
• Send and receive SMS and MMS (photos and group texts via your carrier)
• Dual-SIM picker with sent and delivered ticks
• Quick-reply from notifications and "reply with a message" when declining calls
• Messages stay in Android's standard SMS database—switching to or from Google Messages loses nothing
• Light and dark themes with adjustable text sizes

PRIVACY BY DESIGN
• No internet permission
• No ads, no trackers, no analytics, no accounts, no cloud sync
```

---

## 3. Store Graphics Ready in This Folder

| Asset | File | Play Store Spec |
| --- | --- | --- |
| **App Icon** | `play-store/icon-512.png` | 512 × 512 PNG (opaque) |
| **Feature Graphic** | `play-store/feature-graphic-1024x500.png` | 1024 × 500 PNG |
| **Phone Screenshots** | Pick 4–8 from `docs/screenshots/` (e.g. `inbox-light.png`, `inbox-bank-light.png`, `inbox-otp-light.png`, `conversation-light.png`, `finance-light.png`, `inbox-dark.png`) | Min 2 screenshots, 16:9 or 9:16 |

---

## 4. Permissions Declaration Form (SMS / Default SMS Handler)

Navigate to **Play Console → Policy and program → App content → Permissions declaration**.

- **Core functionality selected:** `Default SMS handler`
- **Why does your app need SMS permissions?** *(paste & tailor if needed)*
  > Sandesh is a full Default SMS and MMS messaging application for Android. Its core purpose is to replace the device's default messaging app so users can send and receive SMS/MMS messages, reply from notifications, handle `sms:`/`smsto:`/`mms:` intents and `RESPOND_VIA_MESSAGE` quick call replies, and locally organize their inbox into Personal, Bank, OTPs, and Deals.
  >
  > Sandesh requests `RoleManager.ROLE_SMS` during setup so the user explicitly chooses Sandesh as their Default SMS app. All processing happens 100% offline on the device—the app explicitly strips the `INTERNET` and `ACCESS_NETWORK_STATE` permissions from its manifest so no SMS or contact data can ever leave the phone.

### Required Demo Video Script (~45 seconds, upload as Unlisted YouTube video)
Record your phone screen showing these exact steps in one continuous clip:
1. **(0:00–0:10)** Open Sandesh for the first time; show the setup screen and tap **Set as default SMS app**, then confirm Sandesh in the Android system dialog.
2. **(0:10–0:20)** Show the sorted inbox tabs (**Personal**, **Bank**, **OTPs**, **Deals**).
3. **(0:20–0:35)** Open a conversation (or tap New Message), send a real SMS to a test number, and receive an incoming SMS reply showing the notification and updated thread.
4. **(0:35–0:45)** Open a bank/OTP tab or Settings briefly to show core messaging organization works locally.

---

## 5. App Content & Policy Questionnaires

- **Privacy Policy:** Paste your published GitHub Pages URL (see Section 6 below).
- **Data Safety:**
  - *Does your app collect or share any of the required user data types?* → **No**
  - *Is all of the user data collected by your app encrypted in transit?* → *(N/A once you answer No)*
- **Ads:** **No**, my app does not contain ads.
- **App Access:** All functionality is available without login/special credentials. *(Note in reviewer instructions if prompted: "Set Sandesh as the Default SMS app when prompted on launch.")*
- **Content Rating (IARC):** Complete questionnaire as a Utility / Communication app (no violence, sexual content, gambling, etc. → typically rates **Everyone / 3+**).
- **Target Audience:** `13+` or `18+` *(avoid selecting under-13 so you don't trigger Families Policy requirements)*.
- **News Apps:** **No**.
- **Government Apps:** **No** *(important: clarifies Sandesh is independent and not affiliated with NIC's "Sandes" app)*.
- **Financial Features:** Select **My app doesn't provide any financial features** *(Sandesh does not offer banking, payments, lending, investments, or financial products—it is strictly an offline SMS client that parses local SMS text on-device)*.
- **Advertising ID:** **No**.

---

## 6. Host `play-store/site/` on GitHub Pages (Keeping Your Code Private)

Your Android codebase (`veluribharath/sandesh`) stays **100% private**.

1. Create a new **public** GitHub repository named **`sandesh-site`** (or **`veluribharath.github.io`**).
2. Replace `YOUR_SUPPORT_EMAIL@gmail.com` in `play-store/site/privacy.html` and `play-store/site/index.html`.
3. Copy **only** the two HTML files (`index.html` and `privacy.html`) into that new public repo and push to `main`.
4. In that public repo, open **Settings → Pages → Build and deployment**:
   - Source: **Deploy from a branch**
   - Branch: `main` / `/ (root)` → **Save**
5. After ~1 minute, your public HTTPS URLs will be live:
   - If repo is `sandesh-site`:
     - Website: `https://veluribharath.github.io/sandesh-site/`
     - Privacy Policy: `https://veluribharath.github.io/sandesh-site/privacy.html`
   - If repo is `veluribharath.github.io` (placed under `/sandesh/`):
     - Website: `https://veluribharath.github.io/sandesh/`
     - Privacy Policy: `https://veluribharath.github.io/sandesh/privacy.html`

---

## 7. Build a Release Bundle Anytime

With your gitignored `keystore.properties` + `sandesh-upload.jks` (from your password manager) in the repo root:

```bash
./gradlew :app:bundleRelease
```

Upload the resulting `app/build/outputs/bundle/release/app-release.aab` to Play Console (start with **Internal testing**, then **Closed testing** with ≥12 opted-in testers for 14 consecutive days for a new Personal account, then apply for **Production**).
