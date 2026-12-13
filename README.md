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
  and a "games only" filter. Only toggled apps get the floating icon and
  automatic bypass.
- **Floating icon** (like Red Magic Game Space) — a ~48dp round draggable
  bubble shown while a toggled app is in the foreground (SYSTEM_ALERT_WINDOW /
  TYPE_APPLICATION_OVERLAY from a foreground service):
  - tap: toggle bypass (green = bypass active, grey = off, red = safety limit),
  - long press: panel with battery %, temperature, current in mA and
    "Hide for this session",
  - snaps to the screen edge, fades after 3 s idle, remembers its position per
    app in DataStore, never blocks touches outside its own area.
- **Auto mode** — foreground service with UsageStatsManager: when a toggled app
  is in front and a charger is connected, the bubble appears (and bypass starts
  if "Start bypass automatically when the app opens" is on). When the app
  closes or the charger unplugs, the bubble disappears and NORMAL is restored.
- **Status card** — charger connected, battery %, temperature, current in mA
  and a "Bypass active" chip (status `Not charging` while `usb/online` is `1`).
- **Settings** — editable node path and values plus a Test button that runs
  bypass for 10 seconds, shows status and `current_now`, then restores normal.

## Safety

NORMAL charging is always written when the app/service stops, the charger
unplugs, a toggled app closes, on any error, and at boot (BOOT_COMPLETED
receiver). Below 20% battery or above 45 °C the bypass is forced off and the
bubble turns red (it unlocks again above 22% / below 43 °C). While bypass is
active the value is re-applied every 10 seconds.

## Build steps (Android Studio)

1. Copy this whole folder to your machine (it is a complete Gradle project,
   including the Gradle wrapper).
2. Open the folder in **Android Studio** (Ladybug or newer) with JDK 17.
3. Let Gradle sync (it downloads Gradle 8.9 and all dependencies, including
   libsu from JitPack).
4. Connect the phone (USB debugging), press **Run**, or
   `Build > Build Bundle(s)/APK(s) > Build APK(s)`.
5. On the phone: grant **root** (Magisk/APatch), **Display over other apps**
   and **Usage access** when asked.

> If Android Studio reports a missing Gradle wrapper, run
> `gradle wrapper --gradle-version 8.9` once in the project root (the
> `gradle/wrapper/gradle-wrapper.jar` is included, so normally this is not
> needed).

## Requirements

- Red Magic 5S (or another device whose charging node matches the one above —
  the node path and values are editable in Settings).
- Root with Magisk or APatch.
- Android 10+ (minSdk 29).
