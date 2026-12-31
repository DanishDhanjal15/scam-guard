# Scam Guard

Android app that notices when a "digital arrest" style scam is unfolding and brings the family in.
It joins weak signs (long call with a stranger, scam message, missed family calls, screen-control app,
payment app opened) into one explained risk level. Hindi and English.

**No server.** All data stays on the phone and the app has no internet permission. Family alerts are normal SMS.

## Modules

| Folder | What it is |
|---|---|
| `core/` | Plain Kotlin: risk engine, message, link, UPI QR and app checks. Unit tested. |
| `app/` | The Android app. |
| `testkit/` | Separate app that posts **simulated** calls and messages. Only debug builds listen to it. |

## Two versions

| | Lite | Full |
|---|---|---|
| Install | Browser download | USB with `adb install` |
| Knows a call is on from | audio state | call notifications |
| Internet call (WhatsApp) caller | not visible, so the app asks | visible unless Android hides it |
| Phone call number | Call Screening role | notification |
| Missed family calls, automatic message check | no | yes |

Google Play Protect in India blocks apps that declare notification access when they come from a browser, chat
or file manager. Lite does not declare it. Both have the same app id, so one replaces the other.

## Build and test

    export JAVA_HOME=~/Android/jdk21
    ./gradlew :core:test
    ./gradlew :app:assembleLiteDebug :app:assembleFullDebug :testkit:assembleDebug

Debug APKs are for testing with the test kit. For a real phone use `./gradlew :app:assembleRelease`.
The release build is signed with the local debug key, so it is not suitable for publishing.

## Risk levels

| Level | Rule |
|---|---|
| Watch | score 15 or more. One signal alone never goes above this. |
| Danger | two or more signals and score 45 or more. Family SMS. |
| Emergency | two or more signals, a payment app opened, and score 55 or more. Stop screen and SMS. |

Points and time limits are in `RiskEngine.kt`. They are hand-chosen starting values, not learned from real cases.

## Limits

- It cannot hear calls or block a payment. The person can continue after the wait.
- WhatsApp, Telegram and phone-dialer notification formats differ by version, phone brand and language.
- **Android 15+ hides notifications that look like they hold a code**, including callers and senders shown as
  phone numbers. Such calls are still timed and guarded, but the number is unknown, so the multi-day
  "same caller" check does not work for them and those messages are not scanned. Use Share to check them.
- Without the contacts permission, a caller shown by name is treated as known.
- Some phone brands stop background apps. Turn off battery limits for Scam Guard there.
- Google Play restricts SMS, all-packages and similar permissions. Publishing would need changes.

- **Xiaomi** blocks screens opened from the background and leaves the listener stopped unless "Display pop-up windows
  while running in background" and "Autostart" are on. Setup asks for both. If the stop screen is blocked, a plain
  window (`GuardOverlay.kt`) is shown instead; a payment app may hide that window, so the permission is still needed.
- Spoken warnings use the alarm volume, so the person on the call may hear them. They can be turned off in Settings.

## Added in 0.3.0

Practice calls with a score, lessons, spoken warnings (offline voices only), family code word with a reminder during
calls with strangers.

## To do

Punjabi, weekly report, alert when monitoring is switched off (needs a server).
