# dsim

**Run Android apps on your Mac without an emulator, from coding agents and Android Studio.**

Google's [Android CLI](https://developer.android.com/tools/agents) ships droidsim (`android apksim`): it runs an
APK natively as a host process. A device costs ~0.5 GB and starts in ~1 s, versus ~4 GB and ~10 s for an emulator,
so every agent can have its own. dsim is the missing glue that makes it practical:

- **One device per agent:** `dsim start` gives each its own `127.0.0.1:PORT`.
- **Fast installs:** `dsim deploy app.apk` takes ~1.5 s (plain `adb install` over a running app stalls ~30 s).
- **UI control:** `dsim ui`, `tap`, `type`, `wait`, `shot` (`adb shell input`, `screencap`, Maestro don't work on droidsim).
- **Android Studio:** the device shows up in the device menu; External Tools fix the Run stall.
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

Android Studio: `dsim studio` (or Tools > External Tools > dsim studio), then pick **droidsim (127.0.0.1:5600)** and
press Run. Once per project, add the `dsim stop-app` External Tool under Run configuration > Before launch.

`dsim help` lists all commands.

## When to use an emulator instead

droidsim has no Google Play Services (Maps, fused location, most Firebase), no permission dialogs, deep links,
background/lifecycle or offline toggles, and isn't suited to release/R8 builds or performance numbers. Keep an
emulator or phone for those and for the final pre-release check.

## More

- [droidsim: benchmarks and limits](https://gist.github.com/tajchert/ccc05e87d94c3ab19b3e986afd504d0a)
- [droidsim control socket protocol](https://gist.github.com/tajchert/c7e45d3c9037e4a82995e634a4856766)

MIT License
