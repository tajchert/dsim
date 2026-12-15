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
- Homebrew formula lives in the separate tap repo `tajchert/homebrew-tap` (`Formula/dsim.rb`).

## Commands
- Tests: `python3 -m unittest discover -s tests -v`
- Syntax check: `python3 -m py_compile dsim`
- Live smoke (needs Android CLI + apksim pack, starts a real device): `./dsim start && ./dsim ls && ./dsim stop`

## Conventions
- Keep it one file and stdlib only (it runs from Android Studio with `/usr/bin/python3` 3.9 and a minimal PATH:
  resolve `android`, `adb`, `aapt2` via `sdk_dir()` / fallbacks, never assume PATH).
- Ports: 5600 = human/Android Studio, 5602-5698 even = agents. Serial `127.0.0.1:<PORT>`, instance `dev<PORT>`.
- Setup must be idempotent, reversible (`dsim setup --remove`), keep users' other content, and back up a file once
  (`*.bak-dsim`) before its first change. Test setup code with a temporary `HOME`.
- Bump `VERSION` in `dsim` and `TESTED_CLI` only after re-checking on that Android CLI version.
