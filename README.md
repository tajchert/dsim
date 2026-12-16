# dsim

**Run Android apps on your Mac without an emulator, from coding agents and Android Studio.**

<p align="center">
  <img src="docs/demo.gif" width="100%" alt="Android Studio Run on droidsim: the app installs in 712 ms, opens in its own window and relayouts live as the window is resized">
</p>
<p align="center"><sub>Run from Android Studio: install in 712 ms, the app opens in its own resizable window (<a href="docs/demo.mp4">MP4</a>).</sub></p>

Google's [Android CLI](https://developer.android.com/tools/agents) ships droidsim (`android apksim`): it runs an
APK natively as a host process. A device costs ~0.5 GB and starts in ~1 s, versus ~4 GB and ~10 s for an emulator,
so every agent can have its own. dsim is the missing glue that makes it practical:

- **One device per agent:** `dsim start` gives each its own `127.0.0.1:PORT`.
- **Fast installs:** `dsim deploy app.apk` takes ~1.5 s. dsim also fixes droidsim's 30 s stall when `adb install` or `am force-stop` hits a running app.
- **UI control:** `dsim ui`, `tap`, `type`, `wait`, `shot` (`adb shell input`, `screencap`, Maestro don't work on droidsim).
- **Android Studio:** the device shows up in the device menu; Run and Stop work.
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

**droidsim Controls** adds a droidsim tool window to Studio: a map for location and routes (draw, import GPX, play at
walk/bike/car speed), screen size presets, rotation, night mode, device pose, light sensor, hardware keys and D-pad,
text input and screenshots. Download `dsim-studio-*.zip` from the
[latest release](https://github.com/tajchert/dsim/releases/latest), then Settings > Plugins > ⚙ > Install Plugin from
Disk. It needs dsim 0.3.0 or newer. Build it yourself with `cd studio-plugin && ./gradlew buildPlugin`.

`dsim help` lists all commands.

## When to use an emulator instead

droidsim has no Google Play Services (Maps, fused location, most Firebase), no permission dialogs, deep links,
background/lifecycle or offline toggles, and isn't suited to release/R8 builds or performance numbers. Keep an
emulator or phone for those and for the final pre-release check.

## More

- [droidsim: benchmarks and limits](https://gist.github.com/tajchert/ccc05e87d94c3ab19b3e986afd504d0a)
- [droidsim control socket protocol](https://gist.github.com/tajchert/c7e45d3c9037e4a82995e634a4856766)

MIT License
