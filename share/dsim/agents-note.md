## Android devices: dsim (droidsim) first
- To run, look at or UI-test a local Android app, use dsim (droidsim: ~0.5 GB, ~1 s start), not an emulator. Read `~/.agents/skills/dsim/SKILL.md` before the first use in a session.
- Start your own device: `export ANDROID_SERIAL=$(dsim start)` (ports 5602+); `dsim stop` when done. Port 5600 is the human's Android Studio device: never use or stop it, or any device you didn't start.
- Install with `dsim deploy <apk>` (~1.5 s, launches and waits for the first frame); `installDebug` / `connectedAndroidTest` work too. Drive the UI with `dsim ui`, `tap`, `type`, `wait`, `shot`; set `location` (or a GPX `route`), `size tablet`, `rotate`, `night`; `adb shell input`, `screencap`, `uiautomator dump` and Maestro don't work there.
- Use an emulator or a phone for Play Services (Maps, fused location, Firebase), permission dialogs, deep links, background/lifecycle, offline, fold postures, R8/release builds, performance, and the final pre-release smoke.
