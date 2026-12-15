# dsim

A small helper that makes droidsim (`android apksim`, the native Android runtime in Google's [Android CLI](https://developer.android.com/tools/agents)) usable from coding agents and Android Studio.

dsim is unofficial and not affiliated with Google. It uses droidsim's undocumented control socket and was tested on Android CLI `1.1.17205650` only. Any `android update` can break it. Run `dsim doctor` after an update.

## Why

droidsim is about 0.5 GB and starts in about 1 s. An API 37 emulator takes about 4 GB and about 10 s. Small devices mean each agent can have its own device.

droidsim has rough edges for this use. dsim works around them:

- `adb install` and `am force-stop` over a running app stall for about 30 s. `dsim deploy` takes about 1.5 s.
- The default serial `emulator-5554` collides with other emulators. dsim gives each agent its own `127.0.0.1:PORT`.
- There is no working UI driver. `adb shell input`, `screencap` and `uiautomator dump` do not work, and Maestro and Appium cannot run. dsim provides `ui`, `tap`, `type`, `wait` and `shot` over the control socket.
- Android Studio Run stalls when the app is already open. A Studio External Tool, `dsim stop-app`, avoids the stall.

## Install

```sh
brew install tajchert/tap/dsim
dsim setup          # Android Studio External Tools + agent skill and notes
dsim doctor
```

Requirements:

- Android CLI (`android`), see https://developer.android.com/tools/agents, with the apksim pack. The first `android apksim` call downloads about 277 MB.
- Android SDK platform-tools (`adb`).
- Android SDK build-tools (`aapt2`), needed by `dsim deploy`.
- Python 3.8+.

Without Homebrew, copy `dsim` and the `share/` folder anywhere. Keep them side by side, and put `dsim` on your `PATH`.

## What `dsim setup` changes

| Target | What is added | Undo |
|---|---|---|
| Android Studio: `tools/External Tools.xml` in every installed `~/Library/Application Support/Google/AndroidStudio*` or `~/.config/Google/AndroidStudio*` | External Tools `dsim stop-app`, `dsim studio`, `dsim stop` | `dsim setup --remove` |
| `~/.agents/skills/dsim` and `~/.claude/skills/dsim` | agent skill (`SKILL.md`) | `dsim setup --remove` |
| `~/.claude/CLAUDE.md`, `$CODEX_HOME/AGENTS.md` (default `~/.codex`), `~/.gemini/GEMINI.md` | a note between `<!-- dsim:begin -->` and `<!-- dsim:end -->` | `dsim setup --remove` |

Notes:

- Setup is idempotent. It keeps the rest of each file.
- Before the first change to a file, setup writes a `*.bak-dsim` backup.
- The note goes into an instruction file only if its tool folder exists. The skill goes to `~/.agents/skills` in every case.
- `--dry-run` prints what would change and writes nothing.
- `--studio` or `--agents` runs only one part. The default is both.
- `--remove` undoes what setup added.
- `--project DIR` adds the note to `DIR/AGENTS.md`, or to `CLAUDE.md` or `GEMINI.md` if one of those exists and `AGENTS.md` does not.
- Run `dsim setup` again after `brew upgrade dsim`.
- Restart Android Studio after setup so it loads the External Tools.

The note that setup adds:

<details>
<summary>agents-note.md</summary>

```markdown
## Android devices: dsim (droidsim) first
- To run, look at or UI-test a local Android app, use dsim (droidsim: ~0.5 GB, ~1 s start), not an emulator. Read `~/.agents/skills/dsim/SKILL.md` before the first use in a session.
- Start your own device: `export ANDROID_SERIAL=$(dsim start)` (ports 5602+); `dsim stop` when done. Port 5600 is the human's Android Studio device: never use or stop it, or any device you didn't start.
- Install with `dsim deploy <apk>` (or `dsim stop-app` before `installDebug` / `connectedAndroidTest`): adb install or force-stop over a running app stalls ~30 s. Drive the UI with `dsim ui`, `tap`, `type`, `wait`, `shot`; `adb shell input`, `screencap`, `uiautomator dump` and Maestro don't work there.
- Use an emulator or a phone for Play Services (Maps, fused location, Firebase), permission dialogs, deep links, background/lifecycle, offline, tablet/foldable, R8/release builds, performance, and the final pre-release smoke.
```

</details>

## Use with agents

Ports:

| Port | Who | Start |
|---|---|---|
| 5600 | you, Android Studio (windowed) | `dsim studio` |
| 5602-5698 (even) | agents, one each | `dsim start` prints `127.0.0.1:<PORT>` |

Never use or stop port 5600. Stop only the devices you started. `dsim ls` shows what runs.

The agent loop:

```sh
export ANDROID_SERIAL=$(dsim start)            # ~1 s
./gradlew :app:assembleDebug -q
dsim deploy app/build/outputs/apk/debug/app-debug.apk   # stop app, install, launch, wait for first frame
dsim ui                                        # on-screen nodes: w0 [l,t,r,b] Class #id "text" [flags]
dsim tap "Sign in"                             # by text, content-desc, id or testTag
dsim tap email_field && dsim type "a@b.c"      # tap the field first, then type
dsim key BACK
dsim wait "Welcome" 10                         # exit 1 on timeout; --gone waits for absence
dsim shot /tmp/screen.png                      # look at it only when the task is a visual check
dsim logcat -d -t 300 '*:E'                    # after a crash `dsim ls` shows no app running
dsim stop
```

For instrumented tests, stop the app first and then run the tests on the same device:

```sh
export ANDROID_SERIAL=$(dsim start)
dsim stop-app
./gradlew :app:connectedDebugAndroidTest
```

Other commands are in `dsim help` below. `dsim ctl help` lists the raw socket commands.

## Use with Android Studio

1. Run `dsim studio`, or use Tools > External Tools > `dsim studio`. This starts the droidsim device on `127.0.0.1:5600`. It shows in Studio's device menu, and the app opens in its own window.
2. Run works. If the app is already open, Studio's force-stop and install stall for about 60 s. Setup adds the External Tool `dsim stop-app`. Add it once per project: Run > Edit Configurations > your app > Before launch > + > Run External Tool > `dsim stop-app`.
3. Logcat works. Filter by tag or text. `package:mine` may stay empty. Apply Changes, Layout Inspector and Attach Debugger over adb do not work.
4. Debugging: `dsim app-debug.apk --debug --window --instance dbg` (`--debug=suspend` waits for the debugger). Then add a Remote JVM Debug run configuration on `localhost:8700`.

## When to use an emulator or a phone instead

- Google Play Services: Maps SDK, fused location, most Firebase. Play Services reports `SERVICE_INVALID` on droidsim.
- Runtime permission dialogs. Everything is pre-granted on droidsim.
- Deep links.
- Background and lifecycle behavior.
- Offline toggles.
- Tablet or foldable in adbd mode.
- WebView inside instrumented tests.
- Camera.
- R8, minified and release builds.
- Performance numbers.
- The final pre-release smoke test.

Platform `LocationManager` works on droidsim. Use `dsim ctl location set LAT LON`.

## Commands

Output of `dsim help`:

```
dsim 0.1.0 - droidsim (android apksim) helper for agents and Android Studio.
Serial = 127.0.0.1:PORT, instance dev<PORT>.
PORT may be omitted when $ANDROID_SERIAL=127.0.0.1:PORT or exactly one instance runs.

Instances
  start [PORT] [--window]     start an adbd instance; prints the serial. No PORT: first free
                              even port 5602+ (agents). Idempotent.
  studio                      start the Android Studio instance: port 5600, with a window
  stop [PORT|--all]           stop instance(s) this wrapper started (by PID tree)
  ls                          list instances started by this wrapper
  doctor                      check CLI version, pack, adb, socket protocol

Setup (re-run after `brew upgrade dsim`)
  setup [--studio] [--agents] [--dry-run]
                              Android Studio External Tools (every installed version) and
                              agent skill (~/.agents/skills, ~/.claude/skills) + a short note in
                              ~/.claude/CLAUDE.md, ~/.codex/AGENTS.md, ~/.gemini/GEMINI.md (only for
                              tools you have). Default: both.
  setup --project DIR         add the short note to DIR/AGENTS.md (or CLAUDE.md / GEMINI.md if no AGENTS.md)
  setup --remove              undo everything setup added

Apps
  deploy [PORT] APK... [--activity pkg/.Act] [--fresh] [--no-launch]
                              stop app via socket, install, launch, wait for first frame
  stop-app [PORT|--all]       stop the running app via socket (do this before a Studio Run)
  logcat [PORT] [ARGS...]     adb logcat on the instance (e.g. -d -t 200 '*:E')

UI (control socket, ms per call)
  ui [PORT] [--all]           compact list of on-screen nodes: bounds class #id "text" [flags]
  tap [PORT] TEXT|ID          tap the node matching text/desc/id/testTag
  tapxy [PORT] X Y            tap display pixels
  type [PORT] TEXT            commit text into the focused field (tap the field first)
  key [PORT] KEY...           BACK, ENTER, DEL, CTRL+A, keycode
  swipe [PORT] X1 Y1 X2 Y2 [MS]
  wait [PORT] TEXT [SECS]     wait until a node matches (exit 1 on timeout); --gone to wait for absence
  shot [PORT] FILE.png        screenshot
  ctl [PORT] COMMAND...       raw socket command, payload to stdout (help, windows, dump-views,
                              location set LAT LON, rotate 90, night yes, input ime, ...)

Anything else is passed to: android --no-metrics apksim -- ...
Tested on Android CLI 1.1.17205650.
```

Anything dsim does not recognize goes to `android --no-metrics apksim --`.

## Background

- [droidsim benchmarks and limits](https://gist.github.com/tajchert/ccc05e87d94c3ab19b3e986afd504d0a)
- [droidsim control socket protocol](https://gist.github.com/tajchert/c7e45d3c9037e4a82995e634a4856766)

## License

MIT. See [LICENSE](LICENSE).
