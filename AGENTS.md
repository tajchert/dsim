# asim

Small helper around apksim (`android apksim`, part of the Android CLI) for coding agents and Android Studio.
Unofficial; apksim's control socket is undocumented and may change with any `android update`.

## Layout
- `asim` - the whole tool: one Python 3.8+ file, stdlib only, no dependencies. Sections: control socket,
  instances, apk helpers, UI helpers, setup, commands.
- `share/asim/SKILL.md` - agent skill installed by `asim setup` (to `~/.agents/skills/asim`, `~/.claude/skills/asim`).
- `share/asim/agents-note.md` - the short note `asim setup` puts between `<!-- asim:begin -->` / `<!-- asim:end -->`
  in `~/.claude/CLAUDE.md`, `$CODEX_HOME/AGENTS.md`, `~/.gemini/GEMINI.md`, or a project file.
- `tests/` - `unittest` tests; they never start apksim and never touch the real `$HOME`.
- `studio-plugin/` - Android Studio plugin "apksim Controls" (Kotlin, IntelliJ Platform Gradle plugin 2.x). It never
  talks to apksim directly: every action runs the `asim` CLI (`AsimCli`), and state comes from `asim state` (JSON).
  `AsimController` (project service) polls it while the tool window is visible and runs commands off the EDT; each
  tab (`*Tab.kt`, registered in `AsimTabs`) renders the selected device.
- Homebrew formula lives in the separate tap repo `tajchert/homebrew-tap` (`Formula/asim.rb`).

## Commands
- Tests: `python3 -m unittest discover -s tests -v`
- Syntax check: `python3 -m py_compile asim`
- Plugin (from `studio-plugin/`, compiles against the local Android Studio, `-PstudioPath=` to override):
  `./gradlew buildPlugin test -q` (zip in `build/distributions/`), `./gradlew runIde` (sandbox Studio with the plugin).
- Live smoke (needs Android CLI + apksim pack, starts a real device): `./asim start && ./asim ls && ./asim stop`

## Conventions
- Keep it one file and stdlib only (it runs from Android Studio with `/usr/bin/python3` 3.9 and a minimal PATH:
  resolve `android`, `adb`, `aapt2` via `sdk_dir()` / fallbacks, never assume PATH).
- Ports: 5600 = human/Android Studio, 5602-5698 even = agents. Serial `127.0.0.1:<PORT>`, instance `dev<PORT>`.
- Setup must be idempotent, reversible (`asim setup --remove`), keep users' other content, and back up a file once
  (`*.bak-asim`) before its first change. Test setup code with a temporary `HOME`.
- Plugin: UI on the EDT only, `asim` calls only through `AsimController.run` (never `AsimCli` on the EDT). Use
  platform components (Kotlin UI DSL `panel {}`, `JBUI` sizes, `AllIcons`, `JBColor`) so it matches Studio in light
  and dark themes. Anything the plugin needs from apksim goes into `asim` first (a command or an `asim state`
  field), with a Python test.
- Bump `VERSION` in `asim` and `TESTED_CLI` only after re-checking on that Android CLI version.
