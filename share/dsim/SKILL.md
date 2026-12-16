---
name: dsim
description: Run, smoke-test and drive local Android apps on droidsim (`android apksim`) through the `dsim` helper - a ~0.5 GB, ~1 s-start Android device that runs APKs natively on the host. Use for launch checks, looking at screens, Compose UI journeys, instrumented tests and one device per parallel agent; also how Android Studio uses it. Prefer it to an emulator unless the task needs Play Services, permission dialogs, deep links, lifecycle/offline, R8 or release checks.
---

# dsim: droidsim for agents

`dsim help` lists every command. Tested on Android CLI `1.1.17205650` (droidsim 0.1.0, AOSP API 37,
phone profile 1080x2400 at 420 dpi). droidsim's control socket is undocumented: after `android update`
run `dsim doctor`, and if it reports a changed protocol, stop and tell the user.

## Ports and ownership

| Port | Who | Start |
|---|---|---|
| 5600 | the human, Android Studio (windowed) | `dsim studio` |
| 5602-5698 (even) | agents, one each | `dsim start` prints `127.0.0.1:<PORT>` |

- Serial is `127.0.0.1:<PORT>`, instance `dev<PORT>`. Export `ANDROID_SERIAL=<serial>`; dsim commands
  then need no PORT, and Gradle and adb use that device.
- Never use or stop 5600, and never stop a device you didn't start. `dsim ls` shows what runs.
- Shell state doesn't persist between tool calls, so pass your PORT explicitly (`dsim stop 5602`) unless
  `ANDROID_SERIAL` is set in the same command. Without either, dsim uses the only running agent device and
  never 5600.
- Stop yours when done: `dsim stop PORT` (kills the process tree by PID; `pkill` patterns don't match it).
- About 0.5 GB per device, so several fit next to Gradle (an emulator takes about 4 GB).

## Agent loop

```sh
export ANDROID_SERIAL=$(dsim start)            # ~1 s
./gradlew :app:assembleDebug -q
dsim deploy app/build/outputs/apk/debug/app-debug.apk   # stop app, install, launch, wait for first frame
dsim clear                                     # wipe app data (fresh install state: onboarding again), relaunch
dsim ui                                        # on-screen nodes: w0 [l,t,r,b] Class #id "text" [flags]
dsim tap "Sign in"                             # by text, content-desc, id or testTag
dsim tap email_field && dsim type "a@b.c"      # tap the field first, then type
dsim key BACK
dsim wait "Welcome" 10                         # exit 1 on timeout; --gone waits for absence
dsim shot /tmp/screen.png                      # look at it only when the task is a visual check
dsim logcat -d -t 300 '*:E'                    # after a crash `dsim ls` shows no app running
dsim stop
```

Raw socket commands (`dsim ctl help`): `ctl input ime` (is a text field focused?), `ctl windows`, `ctl dump-views` (full JSON).
Compose test tags show as `#id` only if the app sets `testTagsAsResourceId = true`.

Launch check without adb: `dsim app.apk --headless --timeout 15 --instance chk`. Exit `124` = started and
stayed up (pass), `1` crash, `2` couldn't start, `3` ANR.

## Device settings

Saved per port and re-applied every time an app starts (also after `deploy` or a Studio Run). `reset` forgets one.

```sh
dsim location 52.2297 21.0122                  # fixed position; `location off|on|state|reset`
dsim location route track.gpx                  # GPX times kept; CSV/text "lat,lon[,dt]" lines also work
dsim location route '52.23,21.01;52.24,21.02' --speed 30 --loop
dsim size tablet                               # phone, phone-small, foldable, tablet, tablet-portrait, tv, wear, auto
dsim size 411x891dp                            # or WxH in px; no arg shows the current size
dsim rotate landscape                          # 0|90|180|270|portrait|landscape|left|right
dsim night on                                  # dark theme; off|auto
dsim sensor pose flat                          # also: sensor list|get NAME|set NAME V... (not saved)
dsim device                                    # show saved settings; `device reset` clears and undoes them
dsim state                                     # JSON: devices, running app, saved + live display/location/night
```

Density is fixed per device, so `size` presets keep the dp size, not the pixel count.

## Saved app states

```sh
dsim snapshot save "Signed in" [PKG]           # copy the app's data (prefs, databases, files); --force overwrites
dsim snapshot restore "Signed in" [PKG]        # put it back (any droidsim device with the app installed)
dsim snapshot list [PKG] [--json]              # newest first
dsim snapshot rename OLD NEW [PKG]; dsim snapshot delete NAME [PKG]
```

A running app is stopped and relaunched (`--no-launch` keeps it stopped). Stored in `~/.apksim/dsim/snapshots/`.
Not included: Keystore keys, accounts, granted permissions. Restoring into a different build only warns.

## Instrumented tests

```sh
export ANDROID_SERIAL=$(dsim start)
dsim stop-app                                  # quit the app (socket)
./gradlew :app:connectedDebugAndroidTest       # app and test APK share instance dev<PORT>
```

Skip tests droidsim can't run: `getprop ro.droidsim` returns `1` there, so use
`assumeFalse("needs Play Services", onDroidsim)`.

## adb traps

| Don't | Why | Do |
|---|---|---|
| `adb install` / `gradlew installDebug` while the app runs | dsim 0.1.2+ devices: fine (<1 s). Devices not started by dsim: ~30 s stall, old process stays | `dsim deploy`, or `dsim stop-app` first |
| `adb shell am force-stop` | dsim 0.1.2+ devices: quits the app. Otherwise ~30 s, no effect | `dsim stop-app` |
| `adb shell input`, `screencap`, `uiautomator dump` | no-ops or unsupported | `dsim tap/type/key/shot/ui` |
| `adb shell 'a; b'`, `sh -c`, `pidof`, `run-as`, `am start -D` | unsupported | one command per `adb shell` |
| Maestro, Appium, UI Automator 2 server | instrumentation kills the app (one app per process) | dsim UI commands |
| `am start -a VIEW -d https://...` with no in-app handler | opens the host's browser | avoid |

Works over adb: `install`, `am start -W -n`, `am instrument`, `pm list/path/clear` (stop the app first),
`getprop`, `settings`, `wm size/density`, `dumpsys package`, `logcat`.

## Use an emulator or a phone instead for

Google Play Services (Maps SDK, fused location, most Firebase; GMS reports `SERVICE_INVALID`), runtime
permission dialogs (everything is pre-granted), deep links, background/lifecycle, offline toggles,
foldable postures (hinge), WebView inside instrumented tests, camera, R8/minified/release builds,
performance numbers, and the final pre-release smoke. Platform `LocationManager` works (`dsim location`).

## Android Studio (the human)

1. `dsim studio` (or Tools > External Tools > dsim: start device) starts **droidsim (127.0.0.1:5600)**. It shows in
   Studio's device menu, and the app opens in its own window.
2. Run, Stop and installs over a running app work: droidsim's own `am force-stop` stops nothing and stalls
   adb ~30 s, so the device's dsim supervisor quits the app over the socket instead. It also relaunches
   Studio's `am start --splashscreen-show-icon` (rejected by droidsim) without the flag. Needs a device
   started by dsim 0.1.2+ (restart an older one: `dsim stop 5600; dsim studio`). Closing the app window
   doesn't end Studio's Run session (droidsim has no `track-jdwp`): press Stop, or just Run again.
   No Before launch step is needed; never put `dsim: stop device` there (it shuts the device down).
3. Logcat works (filter by tag or text; `package:mine` may stay empty). Apply Changes, Layout Inspector and
   Attach Debugger over adb don't.
4. Debugging: `dsim app-debug.apk --debug --window --instance dbg` (`--debug=suspend` waits), then a
   Remote JVM Debug run configuration on `localhost:8700`.
