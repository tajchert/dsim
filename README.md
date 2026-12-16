# dsim

**Run Android apps on your Mac without an emulator, from coding agents and Android Studio.**

<p align="center">
  <img src="docs/demo.gif" width="100%" alt="Android Studio Run on droidsim: the app installs in 811 ms and opens in its own window; the droidsim Controls plugin then switches screen sizes, rotation and dark theme live">
</p>
<p align="center"><sub>Run from Android Studio: install in 811 ms, the app opens in its own window, and the plugin switches size, rotation and theme live (after the first 8 s: 3× speed; <a href="docs/demo.mp4">MP4</a>, 2×).</sub></p>

Google's [Android CLI](https://developer.android.com/tools/agents) ships droidsim (`android apksim`): it runs an
APK natively as a host process. A device costs ~0.5 GB and starts in ~1 s, versus ~4 GB and ~10 s for an emulator,
so every agent can have its own. dsim is the missing glue that makes it practical:

- **One device per agent:** `dsim start` gives each its own `127.0.0.1:PORT`.
- **Fast installs:** `dsim deploy app.apk` takes ~1.5 s. dsim also fixes droidsim's 30 s stall when `adb install` or `am force-stop` hits a running app.
- **UI control:** `dsim ui`, `tap`, `type`, `wait`, `shot` (`adb shell input`, `screencap`, Maestro don't work on droidsim).
- **Android Studio:** the device shows up in the device menu; Run and Stop work.
- **Studio plugin:** live resize (phone, foldable, tablet, TV, wear), location and GPX routes, rotation, night mode, sensors and keys from a tool window. See [below](#android-studio-plugin).
- **Agent instructions:** a skill and a short note for Claude Code, Codex and Gemini CLI.

> Unofficial, not affiliated with Google. Built on droidsim's undocumented control socket, tested on Android CLI
> 1.1.17205650. An `android update` can break it: run `dsim doctor`.

## Install

```sh
brew install tajchert/tap/dsim
dsim setup     # Android Studio External Tools + agent skill and notes (undo: dsim setup --remove)
dsim doctor
```

Needs the Android CLI (`android`), Android SDK (adb, build-tools) and Python 3. macOS Apple Silicon or Linux x86_64.

## Use

Agents (or you, in a terminal):

```sh
export ANDROID_SERIAL=$(dsim start)    # own device, ~1 s
dsim deploy app/build/outputs/apk/debug/app-debug.apk
dsim ui                                # what's on screen
dsim tap "Sign in"; dsim type "hello"; dsim wait "Welcome"
dsim clear                             # wipe app data, restart fresh (onboarding again)
dsim snapshot save "Signed in"         # save app data; later: dsim snapshot restore "Signed in"
dsim shot screen.png
dsim stop
```

Device settings, kept per device and re-applied when the app starts:

```sh
dsim location 52.2297 21.0122                  # or: dsim location route track.gpx [--loop] [--speed 30]
dsim size tablet                               # phone, foldable, tablet, tv, wear, auto, or 411x891dp
dsim rotate landscape; dsim night on; dsim sensor pose flat
dsim device reset
```

Android Studio: `dsim studio` (or Tools > External Tools > dsim: start device), then pick **droidsim (127.0.0.1:5600)** and
press Run.

### Android Studio plugin

**droidsim Controls** is a tool window in Studio for the running droidsim device. It works like the emulator's
Extended Controls, but changes apply in under a second, without restarting the device.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/plugin-dark.png">
  <img src="docs/plugin-light.png" width="100%" alt="droidsim Controls tool window: Location map, Display size presets, App tab with saved app states to restore, Keys and D-pad">
</picture>

- **Resize live:** one click switches to phone, foldable, tablet, TV or wear, or to any custom size in dp or px. The app
  relayouts at once, so you can check layouts across breakpoints without another emulator. Rotation and night mode are
  also one click.
- **Clear app data:** one click (with confirmation) wipes the app's data and restarts it as a fresh install, so the
  onboarding and sign-in show again.
- **Saved app states:** save the app's data (for example a signed-in user) under a name, then restore, rename or
  delete it from a list. Restoring takes about a second, so you skip the sign-in after every clear.
- **Location and routes:** set a position on a map, search for a place, or paste coordinates. You can also draw or
  import a GPX route and play it at walk, bike or car speed, with looping and a live marker.
- **Sensors:** set the device pose (upright, landscape, flat, face down) and the light level, and watch live
  accelerometer, gyroscope and light values.
- **Keys and input:** Back, Home and Recents, a D-pad, Enter, Tab, Esc, Delete, volume and power. You can also type
  text into the app or take a screenshot and copy or save it.
- **Remembered:** settings are kept per device and re-applied on every Run, and the same settings work from the CLI.

Install: download `dsim-studio-*.zip` from the [latest release](https://github.com/tajchert/dsim/releases/latest), then
Settings > Plugins > ⚙ > Install Plugin from Disk. It needs dsim 0.3.0 or newer. To build it yourself:
`cd studio-plugin && ./gradlew buildPlugin`.

`dsim help` lists all commands.

## When to use an emulator instead

droidsim has no Google Play Services (Maps, fused location, most Firebase), no permission dialogs, deep links,
background/lifecycle or offline toggles, and isn't suited to release/R8 builds or performance numbers. Keep an
emulator or phone for those and for the final pre-release check.

## More

- [droidsim: benchmarks and limits](https://gist.github.com/tajchert/ccc05e87d94c3ab19b3e986afd504d0a)
- [droidsim control socket protocol](https://gist.github.com/tajchert/c7e45d3c9037e4a82995e634a4856766)

MIT License
