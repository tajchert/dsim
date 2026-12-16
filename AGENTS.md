# dsim

Small helper around droidsim (`android apksim`, part of the Android CLI) for coding agents and Android Studio.
Unofficial; droidsim's control socket is undocumented and may change with any `android update`.

## Layout
- `dsim` - the whole tool: one Python 3.8+ file, stdlib only, no dependencies. Sections: control socket,
  instances, apk helpers, UI helpers, setup, commands.
- `share/dsim/SKILL.md` - agent skill installed by `dsim setup` (to `~/.agents/skills/dsim`, `~/.claude/skills/dsim`).
- `share/dsim/agents-note.md` - the short note `dsim setup` puts between `<!-- dsim:begin -->` / `<!-- dsim:end -->`
  in `~/.claude/CLAUDE.md`, `$CODEX_HOME/AGENTS.md`, `~/.gemini/GEMINI.md`, or a project file.
- `tests/` - `unittest` tests; they never start droidsim and never touch the real `$HOME`.
- `studio-plugin/` - Android Studio plugin "droidsim Controls" (Kotlin, IntelliJ Platform Gradle plugin 2.x). It never
  talks to droidsim directly: every action runs the `dsim` CLI (`DsimCli`), and state comes from `dsim state` (JSON).
  `DsimController` (project service) polls it while the tool window is visible and runs commands off the EDT; each
  tab (`*Tab.kt`, registered in `DsimTabs`) renders the selected device.
- Homebrew formula lives in the separate tap repo `tajchert/homebrew-tap` (`Formula/dsim.rb`).

## Commands
- Tests: `python3 -m unittest discover -s tests -v`
- Syntax check: `python3 -m py_compile dsim`
- Plugin (from `studio-plugin/`, compiles against the local Android Studio, `-PstudioPath=` to override):
  `./gradlew buildPlugin test -q` (zip in `build/distributions/`), `./gradlew runIde` (sandbox Studio with the plugin).
- Live smoke (needs Android CLI + apksim pack, starts a real device): `./dsim start && ./dsim ls && ./dsim stop`

## Conventions
- Keep it one file and stdlib only (it runs from Android Studio with `/usr/bin/python3` 3.9 and a minimal PATH:
  resolve `android`, `adb`, `aapt2` via `sdk_dir()` / fallbacks, never assume PATH).
- Ports: 5600 = human/Android Studio, 5602-5698 even = agents. Serial `127.0.0.1:<PORT>`, instance `dev<PORT>`.
- Setup must be idempotent, reversible (`dsim setup --remove`), keep users' other content, and back up a file once
  (`*.bak-dsim`) before its first change. Test setup code with a temporary `HOME`.
- Plugin: UI on the EDT only, `dsim` calls only through `DsimController.run` (never `DsimCli` on the EDT). Use
  platform components (Kotlin UI DSL `panel {}`, `JBUI` sizes, `AllIcons`, `JBColor`) so it matches Studio in light
  and dark themes. Anything the plugin needs from droidsim goes into `dsim` first (a command or a `dsim state`
  field), with a Python test.
- Bump `VERSION` in `dsim` and `TESTED_CLI` only after re-checking on that Android CLI version.
