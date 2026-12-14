# Charge Separation

Android app (Kotlin + Jetpack Compose, Material 3 dark UI, minSdk 29) that
controls battery charging on a **rooted Red Magic 5S** (Magisk or APatch),
using the charge-separation trick:

| Action | Root command (tested) |
| --- | --- |
| Bypass ON | `echo 0 > /sys/class/power_supply/main/charging_enabled` |
| NORMAL | `echo 1 > /sys/class/power_supply/main/charging_enabled` |

With bypass on, the status reads `Not charging`, `usb/online` stays `1` and
`current_now` is near `0` — the phone runs from the charger without charging
the battery (less heat while gaming).

## Features

- **Master toggle** — turns the whole Charge Separation system on/off.
- **Manual bypass button** — works while a charger is connected.
- **Apps screen** — installed apps and games with icon, name, toggle, search box
  and a "games only" filter, plus bulk buttons to select all apps, select all
  games or clear the selection. Only toggled apps get the swipe panel and
  automatic bypass.
- **Swipe panel** (like Red Magic Game Space) — while a toggled app is in the
  foreground, a small visible handle sits on the side edge(s) of the screen
  (TYPE_APPLICATION_OVERLAY, FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
  FLAG_LAYOUT_IN_SCREEN): a translucent pill on the side, size adjustable
  24–64 dp ("Handle size"), height adjustable 20–80 % down the side ("Handle
  position", 50 = middle), both sides by default ("Sides": Both / Left /
  Right). Swipe inward at least 48 dp from the side to open the status card
  (a plain tap, short swipe or vertical drag does nothing):
  - a rounded 220×72 dp card with a bolt icon and large text — green
    (`#2E7D32`) "Charge Separation ON" / red (`#C62828`) "Charge Separation
    OFF" (red card plus "Battery low" / "Too hot" while a safety limit forces
    normal charging) and one small line with battery %, temperature and
    current in mA,
  - tap the card to toggle bypass (short vibration; only while a charger is
    connected and there is no safety lockout),
  - it hides after 3 s without touch, when swiped back towards its edge or
    when tapped outside, and has a "Hide for this session" button,
  - a small floating bubble (Game Space barrage-message style, never focus-
    stealing) appears for 2 s when bypass turns ON/OFF automatically
    ("Show bubble when bypass changes", default on),
  - the card state comes from the real hardware state (status `Not charging`
    with a charger online) combined with the requested state, and all overlay
    views are removed when the session ends or the service stops.
- **Auto mode** — foreground service with UsageStatsManager: when a toggled app
  is in front and a charger is connected, the side handles appear (and
  bypass starts if "Start bypass automatically when the app opens" is on).
  When the app closes or the charger unplugs, the handles disappear and
  NORMAL is restored.
- **Status card** — charger connected, battery %, temperature, current in mA
  and a "Bypass active" chip (status `Not charging` while `usb/online` is `1`).
- **Settings** — editable node path and values plus a Test button that runs
  bypass for 10 seconds, shows status and `current_now`, then restores normal.
  Swipe-panel options: "Enable swipe panel" switch, "Handle size" slider
  (24–64 dp), "Handle position" slider (20–80 % down the side), "Sides"
  (Both / Left / Right) and "Show bubble when bypass changes" switch.
- **Log** — collapsible list of the last 50 engine events (foreground changes,
  session start/end, bypass ON/OFF with the reason, root write failures,
  restoreNormal calls) with a *Copy log* button.

## Safety

NORMAL charging is always written when the app/service stops, the charger
unplugs, a toggled app closes, on any error, and at boot (BOOT_COMPLETED
receiver). Below 20% battery or above 45 °C the bypass is forced off and the
panel shows a red card (it unlocks again above 22% / below 43 °C). While
bypass is active the value is re-applied every 10 seconds.

## Build steps (Android Studio)

1. Copy this whole folder to your machine (it is a complete Gradle project,
   including the Gradle wrapper).
2. Open the folder in **Android Studio** (Ladybug or newer) with JDK 17.
3. Let Gradle sync (it downloads Gradle 8.9 and all dependencies from Google
   Maven and Maven Central).
4. Connect the phone (USB debugging), press **Run**, or
   `Build > Build Bundle(s)/APK(s) > Build APK(s)`.
5. On the phone: grant **root** (Magisk/APatch), **Display over other apps**
   and **Usage access** when asked.

> If Android Studio reports a missing Gradle wrapper, run
> `gradle wrapper --gradle-version 8.9` once in the project root (the
> `gradle/wrapper/gradle-wrapper.jar` is included, so normally this is not
> needed).

## Releasing (GitHub Releases)

CI (`.github/workflows/build-apk.yml`) builds the APK and attaches it to a
GitHub Release on every `v*` tag. The workflow signs the release APK with your
keystore; without keystore secrets it falls back to a debug-signed APK so a
release is still produced.

### 1. Create a signing keystore (once)

```bash
keytool -genkeypair -v -keystore release.keystore -alias charge-separation \
  -keyalg RSA -keysize 2048 -validity 10000

# print the base64 to copy into the secret (Linux):
base64 -w0 release.keystore
# (macOS):
base64 -i release.keystore
```

### 2. Add repository secrets

Repo → **Settings → Secrets and variables → Actions → New repository secret**:

| Secret              | Value                                    |
| ------------------- | ---------------------------------------- |
| `KEYSTORE_BASE64`   | base64 output from the command above     |
| `KEYSTORE_PASSWORD` | the keystore password                    |
| `KEY_ALIAS`         | the key alias (`charge-separation`)      |
| `KEY_PASSWORD`      | the key password                         |

### 3. Publish a release

```bash
git tag v1.2.0
git push origin v1.2.0
```

The **Build and Release APK** workflow builds `ChargeSeparation-v1.2.0.apk`,
attaches it to a GitHub Release with generated release notes, and also uploads
it as a workflow artifact. You can trigger it manually as well:
**Actions → Build and Release APK → Run workflow**, enter a tag (e.g. `v1.2.0`).

## Requirements

- Red Magic 5S (or another device whose charging node matches the one above —
  the node path and values are editable in Settings).
- Root with Magisk or APatch.
- Android 10+ (minSdk 29).
