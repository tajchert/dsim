"""Unit tests for the asim CLI. Never starts apksim/adb/android and never touches the real $HOME."""
import contextlib
import importlib.machinery
import importlib.util
import io
import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import unittest
import unittest.mock as mock
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASIM = os.path.join(ROOT, "asim")
_counter = [0]


def load_asim(home):
    """Load a fresh copy of the asim module with HOME pointing at `home`."""
    old = os.environ.get("HOME")
    os.environ["HOME"] = home
    try:
        _counter[0] += 1
        name = f"asim_t{_counter[0]}"
        loader = importlib.machinery.SourceFileLoader(name, ASIM)
        spec = importlib.util.spec_from_loader(name, loader)
        mod = importlib.util.module_from_spec(spec)
        loader.exec_module(mod)
        return mod
    finally:
        if old is None:
            os.environ.pop("HOME", None)
        else:
            os.environ["HOME"] = old


def read(path):
    with open(path) as f:
        return f.read()


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        f.write(text)


class TmpHomeCase(unittest.TestCase):
    def setUp(self):
        self._td = tempfile.TemporaryDirectory()
        self.addCleanup(self._td.cleanup)
        self.home = os.path.realpath(self._td.name)
        self.asim = load_asim(self.home)


class BlockTests(TmpHomeCase):
    NOTE = "use asim\nline two\n"

    def test_append_to_empty(self):
        out = self.asim.upsert_block("", self.NOTE)
        self.assertTrue(out.startswith(self.asim.BEGIN))
        self.assertTrue(out.endswith(self.asim.END + "\n"))
        self.assertIn("use asim\nline two", out)

    def test_append_to_non_empty(self):
        out = self.asim.upsert_block("# mine\nkeep\n", self.NOTE)
        self.assertTrue(out.startswith("# mine\nkeep\n\n" + self.asim.BEGIN))

    def test_idempotent(self):
        once = self.asim.upsert_block("# mine\nkeep\n", self.NOTE)
        self.assertEqual(once, self.asim.upsert_block(once, self.NOTE))
        empty_once = self.asim.upsert_block("", self.NOTE)
        self.assertEqual(empty_once, self.asim.upsert_block(empty_once, self.NOTE))

    def test_replaces_old_content(self):
        old = self.asim.upsert_block("# mine\n", "old note")
        new = self.asim.upsert_block(old, "new note")
        self.assertIn("new note", new)
        self.assertNotIn("old note", new)
        self.assertEqual(new.count(self.asim.BEGIN), 1)
        self.assertTrue(new.startswith("# mine\n"))

    def test_remove_restores_original(self):
        orig = "# mine\nkeep\n"
        self.assertEqual(self.asim.remove_block(self.asim.upsert_block(orig, self.NOTE)), orig)

    def test_remove_only_block_gives_empty(self):
        self.assertEqual(self.asim.remove_block(self.asim.upsert_block("", self.NOTE)), "")

    def test_remove_no_block_is_noop(self):
        self.assertEqual(self.asim.remove_block("# mine\nkeep\n"), "# mine\nkeep\n")

    def test_remove_keeps_text_after_block(self):
        text = self.asim.upsert_block("before\n", self.NOTE) + "\nafter\n"
        out = self.asim.remove_block(text)
        self.assertIn("before", out)
        self.assertIn("after", out)
        self.assertNotIn("asim:", out)


class MergeToolsTests(TmpHomeCase):
    CMD = "/opt/homebrew/bin/asim"
    KTLINT = ('<toolSet name="External Tools"><tool name="ktlint" description="x">'
              '<exec><option name="COMMAND" value="ktlint" /></exec></tool></toolSet>')

    def tools(self, xml):
        return {t.get("name"): t for t in ET.fromstring(xml).findall("tool")}

    def opt(self, tool, name):
        return next(o.get("value") for o in tool.find("exec").findall("option") if o.get("name") == name)

    def test_replaces_pre_016_names(self):
        old = ('<toolSet name="External Tools"><tool name="asim stop"><exec/></tool>'
               '<tool name="asim stop-app"><exec/></tool><tool name="ktlint"><exec/></tool></toolSet>')
        names = sorted(self.tools(self.asim.merge_tools_xml(old, self.CMD)))
        self.assertEqual(names, ["asim: start device", "asim: stop app", "asim: stop device", "ktlint"])

    def test_empty_input(self):
        tools = self.tools(self.asim.merge_tools_xml("", self.CMD))
        self.assertEqual(sorted(tools), ["asim: start device", "asim: stop app", "asim: stop device"])
        expect = {"asim: stop app": "stop-app 5600", "asim: start device": "studio",
                  "asim: stop device": "stop 5600"}
        for name, params in expect.items():
            self.assertEqual(self.opt(tools[name], "COMMAND"), self.CMD)
            self.assertEqual(self.opt(tools[name], "PARAMETERS"), params)

    def test_keeps_unrelated_tool(self):
        tools = self.tools(self.asim.merge_tools_xml(self.KTLINT, self.CMD))
        self.assertIn("ktlint", tools)
        self.assertEqual(len(tools), 4)

    def test_twice_no_duplicates(self):
        once = self.asim.merge_tools_xml(self.KTLINT, self.CMD)
        twice = self.asim.merge_tools_xml(once, self.CMD)
        self.assertEqual(once, twice)
        self.assertEqual(len(ET.fromstring(twice).findall("tool")), 4)

    def test_command_updated_on_rerun(self):
        once = self.asim.merge_tools_xml("", "/old/asim")
        again = self.asim.merge_tools_xml(once, "/new/asim")
        for t in self.tools(again).values():
            self.assertEqual(self.opt(t, "COMMAND"), "/new/asim")

    def test_remove_keeps_others(self):
        merged = self.asim.merge_tools_xml(self.KTLINT, self.CMD)
        out = self.asim.merge_tools_xml(merged, self.CMD, remove=True)
        self.assertEqual(list(self.tools(out)), ["ktlint"])

    def test_remove_returns_empty_when_nothing_left(self):
        merged = self.asim.merge_tools_xml("", self.CMD)
        self.assertEqual(self.asim.merge_tools_xml(merged, self.CMD, remove=True), "")


class SetupBase(unittest.TestCase):
    def setUp(self):
        self._td = tempfile.TemporaryDirectory()
        self.addCleanup(self._td.cleanup)
        self.home = os.path.realpath(self._td.name)

    def run_asim(self, *args, codex_home=None, extra_env=None):
        env = {k: v for k, v in os.environ.items()
               if k not in ("CODEX_HOME", "XDG_CONFIG_HOME", "ANDROID_SERIAL")}
        env["HOME"] = self.home
        if codex_home:
            env["CODEX_HOME"] = codex_home
        env.update(extra_env or {})
        return subprocess.run([sys.executable, ASIM, *args], env=env, capture_output=True,
                              text=True, timeout=60)

    def p(self, *parts):
        return os.path.join(self.home, *parts)

    def snapshot(self):
        snap = {}
        for d, _, files in os.walk(self.home):
            if os.path.relpath(d, self.home).startswith(os.path.join("Library", "Caches")):
                continue  # macOS system python writes its bytecode cache under $HOME
            for f in files:
                path = os.path.join(d, f)
                with open(path, "rb") as fh:
                    snap[os.path.relpath(path, self.home)] = fh.read()
        return snap


class SetupE2ETests(SetupBase):
    ORIG_CLAUDE = "# my claude rules\nbe nice\n"

    def build_home(self):
        for d in (".claude", ".codex", ".gemini"):
            os.makedirs(self.p(d))
        write(self.p(".claude", "CLAUDE.md"), self.ORIG_CLAUDE)
        self.g1 = self.p("Library", "Application Support", "Google", "AndroidStudio2025.1.1")
        self.g2 = self.p("Library", "Application Support", "Google", "AndroidStudio2026.2.3")
        os.makedirs(self.g1)
        self.ktlint = ('<toolSet name="External Tools"><tool name="ktlint" description="x">'
                       '<exec><option name="COMMAND" value="ktlint" /></exec></tool></toolSet>\n')
        write(os.path.join(self.g2, "tools", "External Tools.xml"), self.ktlint)

    def xml(self, d):
        return os.path.join(d, "tools", "External Tools.xml")

    def test_full_cycle(self):
        self.build_home()
        r = self.run_asim("setup")
        self.assertEqual(r.returncode, 0, r.stderr + r.stdout)
        files = [self.p(".claude", "CLAUDE.md"), self.p(".codex", "AGENTS.md"),
                 self.p(".gemini", "GEMINI.md")]
        for f in files:
            self.assertIn("<!-- asim:begin", read(f), f)
            self.assertIn("<!-- asim:end -->", read(f), f)
        self.assertTrue(read(files[0]).startswith(self.ORIG_CLAUDE))
        for root in (".agents", ".claude"):
            skill = self.p(root, "skills", "asim", "SKILL.md")
            self.assertTrue(os.path.isfile(skill), skill)
            self.assertTrue(os.path.isfile(self.p(root, "skills", "asim", ".asim-managed")))
        for d in (self.g1, self.g2):
            names = [t.get("name") for t in ET.parse(self.xml(d)).getroot().findall("tool")]
            for n in ("asim: start device", "asim: stop app", "asim: stop device"):
                self.assertIn(n, names)
        self.assertIn("ktlint", read(self.xml(self.g2)))
        self.assertEqual(read(self.p(".claude", "CLAUDE.md.bak-asim")), self.ORIG_CLAUDE)

        # second run: up to date, nothing changes
        before = self.snapshot()
        r2 = self.run_asim("setup")
        self.assertEqual(r2.returncode, 0, r2.stderr)
        self.assertIn("up to date", r2.stdout)
        self.assertEqual(before, self.snapshot())

        # remove
        r3 = self.run_asim("setup", "--remove")
        self.assertEqual(r3.returncode, 0, r3.stderr)
        self.assertEqual(read(files[0]), self.ORIG_CLAUDE)
        self.assertFalse(os.path.exists(files[1]))
        self.assertFalse(os.path.exists(files[2]))
        self.assertFalse(os.path.exists(self.p(".agents", "skills", "asim")))
        self.assertFalse(os.path.exists(self.p(".claude", "skills", "asim")))
        names = [t.get("name") for t in ET.parse(self.xml(self.g2)).getroot().findall("tool")]
        self.assertEqual(names, ["ktlint"])
        self.assertFalse(os.path.exists(self.xml(self.g1)))

    def test_dry_run_writes_nothing(self):
        self.build_home()
        before = self.snapshot()
        dirs = lambda: sorted(d for d, _, _ in os.walk(self.home) if "Caches" not in d)
        dirs_before = dirs()
        r = self.run_asim("setup", "--dry-run")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("dry run", r.stdout)
        self.assertEqual(before, self.snapshot())
        self.assertEqual(dirs_before, dirs())

    def test_foreign_skill_dir_left_alone(self):
        os.makedirs(self.p(".claude"))
        write(self.p(".agents", "skills", "asim", "SKILL.md"), "someone else's skill\n")
        r = self.run_asim("setup")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(read(self.p(".agents", "skills", "asim", "SKILL.md")), "someone else's skill\n")
        self.assertFalse(os.path.exists(self.p(".agents", "skills", "asim", ".asim-managed")))
        self.assertIn("left alone", r.stdout)
        # claude skill dir is still installed
        self.assertTrue(os.path.isfile(self.p(".claude", "skills", "asim", "SKILL.md")))
        # --remove must not delete the foreign one
        self.run_asim("setup", "--remove")
        self.assertTrue(os.path.isfile(self.p(".agents", "skills", "asim", "SKILL.md")))

    def test_only_codex_with_codex_home_elsewhere(self):
        os.makedirs(self.p(".codex"))
        other = self.p("elsewhere", "codex")
        os.makedirs(other)
        r = self.run_asim("setup", "--agents", codex_home=other)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("<!-- asim:begin", read(os.path.join(other, "AGENTS.md")))
        self.assertFalse(os.path.exists(self.p(".codex", "AGENTS.md")))
        self.assertTrue(os.path.isfile(self.p(".agents", "skills", "asim", "SKILL.md")))

    def test_only_codex_dir(self):
        os.makedirs(self.p(".codex"))
        r = self.run_asim("setup", "--agents")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("<!-- asim:begin", read(self.p(".codex", "AGENTS.md")))
        self.assertFalse(os.path.exists(self.p(".claude")))

    def test_nothing_installed_still_installs_agents_skill(self):
        r = self.run_asim("setup", "--agents")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertTrue(os.path.isfile(self.p(".agents", "skills", "asim", "SKILL.md")))

    def test_unparseable_tools_xml_left_alone(self):
        d = self.p("Library", "Application Support", "Google", "AndroidStudio2026.1")
        write(self.xml(d), "<not xml")
        r = self.run_asim("setup", "--studio")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(read(self.xml(d)), "<not xml")

    def test_project_prefers_agents_then_claude_then_creates(self):
        proj_a = self.p("pa")
        write(os.path.join(proj_a, "AGENTS.md"), "# a\n")
        write(os.path.join(proj_a, "CLAUDE.md"), "@AGENTS.md\n")
        self.assertEqual(self.run_asim("setup", "--project", proj_a).returncode, 0)
        self.assertIn("asim:begin", read(os.path.join(proj_a, "AGENTS.md")))
        self.assertEqual(read(os.path.join(proj_a, "CLAUDE.md")), "@AGENTS.md\n")

        proj_c = self.p("pc")
        write(os.path.join(proj_c, "CLAUDE.md"), "# c\n")
        self.assertEqual(self.run_asim("setup", "--project", proj_c).returncode, 0)
        self.assertIn("asim:begin", read(os.path.join(proj_c, "CLAUDE.md")))
        self.assertFalse(os.path.exists(os.path.join(proj_c, "AGENTS.md")))

        proj_n = self.p("pn")
        os.makedirs(proj_n)
        self.assertEqual(self.run_asim("setup", "--project", proj_n).returncode, 0)
        self.assertIn("asim:begin", read(os.path.join(proj_n, "AGENTS.md")))

        # remove restores
        self.run_asim("setup", "--project", proj_a, "--remove")
        self.assertEqual(read(os.path.join(proj_a, "AGENTS.md")), "# a\n")
        self.run_asim("setup", "--project", proj_n, "--remove")
        self.assertFalse(os.path.exists(os.path.join(proj_n, "AGENTS.md")))

    def test_project_bad_dir(self):
        r = self.run_asim("setup", "--project", self.p("nope"))
        self.assertNotEqual(r.returncode, 0)


class ResolvePortTests(TmpHomeCase):
    def setUp(self):
        super().setUp()
        patcher = mock.patch.dict(os.environ, {}, clear=False)
        patcher.start()
        self.addCleanup(patcher.stop)
        os.environ.pop("ANDROID_SERIAL", None)

    def test_forms(self):
        for arg in ("5602", "127.0.0.1:5602", "dev5602", "localhost:5602", 5602):
            self.assertEqual(self.asim.resolve_port(arg), 5602, arg)

    def test_env_serial(self):
        os.environ["ANDROID_SERIAL"] = "127.0.0.1:5604"
        self.assertEqual(self.asim.resolve_port(), 5604)

    def test_junk(self):
        for arg in ("abc", "dev", "127.0.0.1:x", "12ab"):
            with self.assertRaises(SystemExit, msg=arg), contextlib.redirect_stderr(io.StringIO()):
                self.asim.resolve_port(arg)

    def test_no_arg_no_instances(self):
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            self.asim.resolve_port()
        self.assertIsNone(self.asim.resolve_port(required=False))

    def test_only_running_agent_device(self):
        with mock.patch.object(self.asim, "known_ports", return_value=[5600, 5602]):
            self.assertEqual(self.asim.resolve_port(), 5602)

    def test_studio_device_never_implicit(self):
        with mock.patch.object(self.asim, "known_ports", return_value=[5600]):
            with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
                self.asim.resolve_port()
            self.assertIsNone(self.asim.resolve_port(required=False))
            self.assertEqual(self.asim.resolve_port("5600"), 5600)


def node(bounds, **kw):
    n = {"bounds": bounds}
    n.update(kw)
    return n


DUMP = {"windows": [
    {"root": node([0, 0, 1080, 2400], **{"class": "android.widget.FrameLayout"}, children=[
        node([100, 200, 500, 300], **{"class": "android.widget.Button"}, text="Login", clickable=True, id="btn_login"),
        node([100, 400, 500, 500], **{"class": "android.widget.TextView"}, text="Login help"),
        node([100, 600, 500, 700], **{"class": "android.widget.TextView"}, text="Hidden", shown=False),
        node([100, 800, 500, 900], **{"class": "android.widget.TextView"}, text="Gone", visibility="GONE"),
        node([100, 800, 500, 900], **{"class": "android.widget.TextView"}, text="Invis", visibility="INVISIBLE"),
        node([100, 1000, 100, 1100], **{"class": "android.widget.TextView"}, text="ZeroWidth"),
        node(None, **{"class": "android.widget.TextView"}, text="NoBounds"),
        # duplicated compose nodes
        node([100, 1200, 500, 1300], **{"class": "androidx.compose.ui.platform.ComposeView"}, text="Dup", testTag="dup"),
        node([100, 1200, 500, 1300], **{"class": "androidx.compose.ui.platform.ComposeView"}, text="Dup", testTag="dup"),
        node([100, 1400, 500, 1500], **{"class": "android.view.View"}),  # uninteresting
    ])},
    {"root": node([200, 150, 900, 450], **{"class": "android.app.Dialog"}, children=[
        node([300, 250, 700, 350], **{"class": "android.widget.TextView"}, text="Login", clickable=False),
        node([300, 360, 700, 440], **{"class": "android.widget.Button"}, text="Login", clickable=True),
    ])},
]}


class UiTests(TmpHomeCase):
    def setUp(self):
        super().setUp()
        p = mock.patch.object(self.asim, "ctl_json", return_value=DUMP)
        p.start()
        self.addCleanup(p.stop)

    def texts(self):
        return [n.get("text") for _, n, _ in self.asim.shown_nodes(5600)]

    def test_shown_nodes_filters(self):
        texts = self.texts()
        for bad in ("Hidden", "Gone", "Invis", "ZeroWidth", "NoBounds"):
            self.assertNotIn(bad, texts)
        for good in ("Login", "Login help", "Dup"):
            self.assertIn(good, texts)

    def test_shown_nodes_window_index_and_depth(self):
        res = list(self.asim.shown_nodes(5600))
        self.assertEqual(res[0][0], 0)
        self.assertEqual(res[0][2], 0)
        self.assertEqual({wi for wi, _, _ in res}, {0, 1})
        self.assertTrue(any(d == 1 for _, _, d in res))

    def test_find_topmost_window_and_clickable(self):
        n = self.asim.find(5600, "Login")
        self.assertEqual(n["bounds"], [300, 360, 700, 440])  # window 1, clickable one

    def test_find_exact_beats_substring(self):
        n = self.asim.find(5600, "Login help")
        self.assertEqual(n["text"], "Login help")
        # "login" is not an exact match (case-sensitive) -> substring pass, topmost window wins
        n = self.asim.find(5600, "login")
        self.assertEqual(n["bounds"], [300, 360, 700, 440])

    def test_find_exact_over_substring_same_window(self):
        dump = {"windows": [{"root": node([0, 0, 100, 100], children=[
            node([0, 0, 50, 50], text="Sign in with Google", clickable=True),
            node([50, 50, 100, 100], text="Sign in"),
        ])}]}
        with mock.patch.object(self.asim, "ctl_json", return_value=dump):
            self.assertEqual(self.asim.find(5600, "Sign in")["text"], "Sign in")
            self.assertEqual(self.asim.find(5600, "google")["text"], "Sign in with Google")

    def test_find_by_id_testtag_and_none(self):
        self.assertEqual(self.asim.find(5600, "btn_login")["text"], "Login")
        self.assertEqual(self.asim.find(5600, "dup")["text"], "Dup")
        self.assertIsNone(self.asim.find(5600, "Hidden"))
        self.assertIsNone(self.asim.find(5600, "nothing here"))

    def test_center(self):
        self.assertEqual(self.asim.center({"bounds": [100, 200, 500, 301]}), (300, 250))

    def test_describe_format(self):
        n = node([1, 2, 3, 4], **{"class": "android.widget.Button"}, id="b1", text="Hi", desc="d",
                 hint="h", clickable=True, checked=True, enabled=False, error="bad")
        self.assertEqual(self.asim.describe(n),
                         '[1,2,3,4] Button #b1 "Hi" desc="d" hint="h" '
                         '[clickable,checked,disabled,error="bad"]')

    def test_describe_testtag_and_unicode(self):
        n = node([0, 0, 1, 1], testTag="t", text="zażółć")
        self.assertEqual(self.asim.describe(n), '[0,0,1,1]  #t "zażółć"')

    def test_ui_no_duplicates_and_filters(self):
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            self.asim.ui(5600)
        lines = buf.getvalue().splitlines()
        self.assertEqual(len(lines), len(set(lines)))
        self.assertEqual(sum(1 for l in lines if '"Dup"' in l), 1)
        self.assertFalse(any("Hidden" in l or "Gone" in l for l in lines))
        # uninteresting View only with --all
        self.assertFalse(any("[100,1400,500,1500]" in l for l in lines))
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            self.asim.ui(5600, everything=True)
        self.assertTrue(any("[100,1400,500,1500]" in l for l in buf.getvalue().splitlines()))
        self.assertTrue(lines[0].startswith("w0 "))


class SocketTests(TmpHomeCase):
    def setUp(self):
        super().setUp()
        self.path = f"/tmp/asimtest-{os.getpid()}.sock"
        if os.path.exists(self.path):
            os.remove(self.path)
        p = mock.patch.object(self.asim, "sock_path", lambda port: self.path)
        p.start()
        self.addCleanup(p.stop)
        self.addCleanup(lambda: os.path.exists(self.path) and os.remove(self.path))
        self.requests = []
        self.server = None

    def serve(self, handler):
        srv = socket.socket(socket.AF_UNIX)
        srv.bind(self.path)
        srv.listen(5)
        srv.settimeout(0.05)
        stop = threading.Event()

        def loop():
            while not stop.is_set():
                try:
                    c, _ = srv.accept()
                except socket.timeout:
                    continue
                except OSError:
                    return
                with c:
                    buf = b""
                    while True:
                        d = c.recv(4096)
                        if not d:
                            break
                        buf += d
                    line = buf.decode().rstrip("\n")
                    self.requests.append(line)
                    c.sendall(handler(line))

        t = threading.Thread(target=loop, daemon=True)
        t.start()

        def cleanup():
            stop.set()
            srv.close()
            t.join(2)
        self.addCleanup(cleanup)

    def test_text_payload(self):
        self.serve(lambda line: b"OK 5\nhello" if line == "ping" else b"ERR nope\n")
        self.assertEqual(self.asim.ctl(5650, "ping"), b"hello")
        self.assertEqual(self.requests, ["ping"])

    def test_binary_payload(self):
        png = b"\x89PNG\r\n\x1a\n\x00\x01\n\xff" * 3000  # > one recv chunk, contains newlines
        self.serve(lambda line: b"OK %d\n" % len(png) + png)
        self.assertEqual(self.asim.ctl(5650, "screenshot"), png)

    def test_err_raises(self):
        self.serve(lambda line: b"ERR bad command\n")
        with self.assertRaises(self.asim.SockError) as cm:
            self.asim.ctl(5650, "zzz")
        self.assertIn("bad command", str(cm.exception))

    def test_bad_reply_raises(self):
        self.serve(lambda line: b"WAT\n")
        with self.assertRaises(self.asim.SockError):
            self.asim.ctl(5650, "x")

    def test_no_socket_raises(self):
        with self.assertRaises(self.asim.SockError):
            self.asim.ctl(5650, "ping")

    def test_stale_socket_file_raises(self):
        s = socket.socket(socket.AF_UNIX)
        s.bind(self.path)
        s.close()  # file remains, nobody listening
        with self.assertRaises(self.asim.SockError):
            self.asim.ctl(5650, "ping")

    def test_app_running(self):
        self.assertFalse(self.asim.app_running(5650))
        self.serve(lambda line: b"OK 0\n")
        self.assertTrue(self.asim.app_running(5650))

    def test_app_running_false_on_err(self):
        self.serve(lambda line: b"ERR no\n")
        self.assertFalse(self.asim.app_running(5650))

    def test_ctl_json(self):
        self.serve(lambda line: b'OK 13\n{"a": [1, 2]}')
        self.assertEqual(self.asim.ctl_json(5650, "windows"), {"a": [1, 2]})

    def test_default_sock_path(self):
        d = load_asim(self.home)
        self.assertEqual(d.sock_path(5650),
                         os.path.join(self.home, ".apksim", "run", "dev5650", "control.sock"))


class CliTests(SetupBase):
    def test_version(self):
        r = self.run_asim("--version")
        self.assertEqual(r.returncode, 0)
        self.assertRegex(r.stdout, r"^asim \d+\.\d+\.\d+")

    def test_help(self):
        for arg in ("help", "--help", "-h"):
            r = self.run_asim(arg)
            self.assertEqual(r.returncode, 0, arg)
            self.assertIn("setup", r.stdout)
            self.assertIn("stop-app", r.stdout)

    def test_no_args_prints_help(self):
        r = self.run_asim()
        self.assertEqual(r.returncode, 0)
        self.assertIn("Instances", r.stdout)


class RejectedAmArgsTests(TmpHomeCase):
    REQ = ('droidsim-ctl: request: am ["start", "-n", "a.b/.Main", "-a", "android.intent.action.MAIN", '
           '"-c", "android.intent.category.LAUNCHER"%s]')

    def log(self, text):
        path = os.path.join(self.home, "app.log")
        write(path, text)
        return path

    def test_splash_flag_then_quit_returns_clean_args(self):
        p = self.log(self.REQ % ', "--splashscreen-show-icon"' + "\ndroidsim-ctl: request: quit\n")
        self.assertEqual(self.asim.rejected_am_args(p),
                         ["start", "-n", "a.b/.Main", "-a", "android.intent.action.MAIN",
                          "-c", "android.intent.category.LAUNCHER"])

    def test_supported_args_are_left_alone(self):
        p = self.log(self.REQ % "" + "\ndroidsim-ctl: request: quit\n")
        self.assertIsNone(self.asim.rejected_am_args(p))

    def test_flag_without_quit_is_left_alone(self):
        p = self.log(self.REQ % ', "--splashscreen-show-icon"' + "\nsomething else\n")
        self.assertIsNone(self.asim.rejected_am_args(p))

    def test_missing_log(self):
        self.assertIsNone(self.asim.rejected_am_args(os.path.join(self.home, "nope.log")))



class ForceStopRegexTests(TmpHomeCase):
    def test_force_stop_regex(self):
        self.assertTrue(self.asim.FORCE_STOP_RE.search(
            '12-16 00:44:26.437 1 2 I droidsim-ctl: request: am ["force-stop", "dev5650"]'))
        self.assertIsNone(self.asim.FORCE_STOP_RE.search('droidsim-ctl: request: am ["start", "-n", "a/.B"]'))


GPX = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>
<trkpt lat="52.2297" lon="21.0122"><ele>100</ele><time>2026-12-16T10:00:00Z</time></trkpt>
<trkpt lat="52.2310" lon="21.0150"><ele>101</ele><time>2026-12-16T10:00:02.500Z</time></trkpt>
<trkpt lat="52.2330" lon="21.0180"><time>2026-12-16T10:00:05Z</time></trkpt>
</trkseg></trk></gpx>"""


class DeviceSettingsTests(TmpHomeCase):
    def test_state_json_without_app(self):
        import json as _json
        self.asim.save_settings(5602, {"night": "yes"})
        with mock.patch.object(self.asim, "known_ports", return_value=[5600, 5602]), \
                mock.patch.object(self.asim, "read_pid", return_value=42), \
                mock.patch.object(self.asim, "app_running", return_value=False):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                self.asim.cmd_state([])
        d = _json.loads(out.getvalue())
        self.assertEqual([x["role"] for x in d["devices"]], ["studio", "agent"])
        self.assertEqual(d["devices"][1]["settings"], {"night": "yes"})
        self.assertIsNone(d["devices"][1]["live"])
        self.assertEqual(d["presets"]["tablet"], [2560, 1600, 320])

    def test_size_presets_keep_dp(self):
        self.assertEqual(self.asim.parse_size("phone", 420), (1080, 2400))
        self.assertEqual(self.asim.parse_size("tablet", 420), (3360, 2100))
        self.assertEqual(self.asim.parse_size("tablet", 320), (2560, 1600))
        self.assertEqual(self.asim.parse_size("800x1280dp", 420), (2100, 3360))
        self.assertEqual(self.asim.parse_size("1600x2560", 420), (1600, 2560))
        for bad in ("huge", "10x10", "1600", "x2560"):
            with self.assertRaises(ValueError, msg=bad):
                self.asim.parse_size(bad, 420)

    def test_gpx_route_keeps_times_and_altitude(self):
        path = os.path.join(self.home, "r.gpx")
        write(path, GPX)
        pts = self.asim.read_route(path)
        self.assertEqual([p[3] for p in pts], [None, 2.5, 2.5])
        self.assertEqual(self.asim.route_spec(pts),
                         "52.229700,21.012200,100.0,0;52.231000,21.015000,101.0,2.5;52.233000,21.018000,2.5")

    def test_text_route_and_speed(self):
        pts = self.asim.read_route("lat,lon\n52.0,21.0  # start\n52.01,21.0\n")
        self.assertEqual(len(pts), 2)
        spec = self.asim.route_spec(pts, speed_kmh=36)  # 10 m/s over ~1112 m
        self.assertAlmostEqual(float(spec.split(";")[1].rsplit(",", 1)[1]), 111.2, delta=0.5)
        self.assertEqual(len(self.asim.read_route("52.0,21.0;52.1,21.1;52.2,21.2,5")), 3)
        with self.assertRaises(ValueError):
            self.asim.read_route("52.0,21.0")

    def test_long_route_is_downsampled_with_ends(self):
        pts = [(52 + i * 1e-4, 21.0, None, 1.0) for i in range(2000)]
        spec = self.asim.route_spec(pts).split(";")
        self.assertLessEqual(len(spec), self.asim.ROUTE_MAX_POINTS)
        self.assertTrue(spec[0].startswith("52.000000,21.000000"))
        self.assertTrue(spec[-1].startswith("52.199900,21.000000"))
        self.assertAlmostEqual(sum(float(p.rsplit(",", 1)[1]) for p in spec), 1999, delta=1)

    def test_setting_commands(self):
        sc = self.asim.setting_commands
        self.assertEqual(sc("size", [1600, 2560]), ["resize 1600 2560"])
        self.assertEqual(sc("night", "yes"), ["night yes"])
        self.assertEqual(sc("pose", "flat"), ["sensor pose flat"])
        self.assertEqual(sc("location", {"kind": "off"}), ["location disable"])
        self.assertEqual(sc("location", {"kind": "set", "args": [52.2297, 21.0122]}),
                         ["location enable", "location set 52.2297 21.0122"])
        self.assertEqual(sc("location", {"kind": "set", "args": [-33.8568123, 151.2153456]}),
                         ["location enable", "location set -33.8568123 151.2153456"])
        self.assertEqual(sc("location", {"kind": "route", "points": "1,2,0;3,4,5", "loop": True}),
                         ["location enable", "location route loop 1,2,0;3,4,5"])

    def test_settings_roundtrip_and_clear(self):
        self.asim.save_settings(5602, {"night": "yes"})
        self.assertEqual(self.asim.load_settings(5602), {"night": "yes"})
        self.asim.save_settings(5602, {})
        self.assertFalse(os.path.exists(self.asim.settings_path(5602)))
        self.assertEqual(self.asim.load_settings(5602), {})

    def test_apply_order_and_rotated_size(self):
        sent = []

        def fake_ctl(port, line, timeout=15):
            sent.append(line)
            return b'{"rotation": 90}' if line == "display" else b""
        with mock.patch.object(self.asim, "ctl", side_effect=fake_ctl):
            errs = self.asim.apply_settings(5602, {"night": "yes", "size": [1600, 2560], "pose": "flat"})
        self.assertEqual(errs, [])
        self.assertEqual([c for c in sent if c != "display"],
                         ["resize 2560 1600", "night yes", "sensor pose flat"])


class ClearAppTests(TmpHomeCase):
    """asim clear: pick the package, pm clear, relaunch only what was running."""

    def run_clear(self, running=None, installed=("com.a",), pkg=None, launch=None, pm_out="Success\n"):
        calls = []

        def fake_adb(serial, *args, **kw):
            calls.append(args)
            out = pm_out if args[:3] == ("shell", "pm", "clear") else \
                "".join(f"package:{p}\n" for p in installed)
            return mock.Mock(stdout=out, stderr="", returncode=0)

        with mock.patch.object(self.asim, "adb", side_effect=fake_adb), \
                mock.patch.object(self.asim, "running_package", return_value=running), \
                mock.patch.object(self.asim, "stop_app") as stop, \
                mock.patch.object(self.asim, "installed_apk", return_value="/x/base.apk"), \
                mock.patch.object(self.asim, "badging", return_value=("com.a", "com.a.Main")), \
                mock.patch.object(self.asim, "launch") as launch_mock, \
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            self.asim.clear_app(5602, pkg, launch)
        clears = [c[3] for c in calls if c[:3] == ("shell", "pm", "clear")]
        return clears, stop.called, launch_mock.call_args

    def test_running_app_is_cleared_and_relaunched(self):
        clears, stopped, launched = self.run_clear(running="com.a")
        self.assertEqual(clears, ["com.a"])
        self.assertTrue(stopped)
        self.assertEqual(launched.args[1], "com.a/com.a.Main")

    def test_only_installed_app_when_none_running(self):
        clears, stopped, launched = self.run_clear(running=None)
        self.assertEqual(clears, ["com.a"])
        self.assertFalse(stopped)
        self.assertIsNone(launched)

    def test_several_installed_needs_a_name(self):
        with self.assertRaises(SystemExit):
            self.run_clear(running=None, installed=("com.a", "com.b"))
        clears, _, _ = self.run_clear(running=None, installed=("com.a", "com.b"), pkg="com.b")
        self.assertEqual(clears, ["com.b"])

    def test_other_app_running_is_left_alone(self):
        clears, stopped, launched = self.run_clear(running="com.other", pkg="com.a")
        self.assertEqual(clears, ["com.a"])
        self.assertFalse(stopped)
        self.assertIsNone(launched)

    def test_flags_and_failure(self):
        _, _, launched = self.run_clear(running="com.a", launch=False)
        self.assertIsNone(launched)
        _, _, launched = self.run_clear(running=None, launch=True)
        self.assertIsNotNone(launched)
        with self.assertRaises(SystemExit):
            self.run_clear(running=None, pm_out="Failed\n")


class SnapshotTests(TmpHomeCase):
    """asim snapshot: copy the app's host data dirs, restore with staging, rename, delete."""
    PKG = "com.a"

    def setUp(self):
        super().setUp()
        root = os.path.join(self.home, ".apksim", "run", "dev5602")
        self.data = os.path.join(root, "data", "data", self.PKG)
        self.de = os.path.join(root, "data", "user_de", "0", self.PKG)
        for d in (self.data, self.de):
            os.makedirs(os.path.join(d, "cache"))
        self.write("shared_prefs/p.xml", "logged-in")
        self.write("cache/big.bin", "x")
        self.info = {"packageName": self.PKG, "dataDir": f"/data/data/{self.PKG}",
                     "deDataDir": f"/data/user_de/0/{self.PKG}", "versionCode": 1, "versionName": "1.0",
                     "apkSha256": "aa"}
        os.makedirs(os.path.join(root, "data", "system"))
        self.write_info()
        for name, kw in (("running_package", {"return_value": None}), ("stop_app", {}), ("relaunch", {}),
                         ("installed_packages", {"return_value": [self.PKG]})):
            p = mock.patch.object(self.asim, name, **kw)
            setattr(self, name, p.start())
            self.addCleanup(p.stop)

    def write_info(self):
        path = os.path.join(self.home, ".apksim", "run", "dev5602", "data", "system", "packages.json")
        with open(path, "w") as f:
            json.dump({"packages": [self.info]}, f)

    def write(self, rel, text):
        os.makedirs(os.path.dirname(os.path.join(self.data, rel)), exist_ok=True)
        with open(os.path.join(self.data, rel), "w") as f:
            f.write(text)

    def cli(self, *args):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            self.asim.cmd_snapshot(list(args))
        return out.getvalue()

    def test_save_clear_restore(self):
        self.cli("5602", "save", "Logged in")
        snap = os.path.join(self.home, ".apksim", "asim", "snapshots", self.PKG, "Logged in")
        self.assertTrue(os.path.exists(os.path.join(snap, "data", "shared_prefs", "p.xml")))
        self.assertFalse(os.path.exists(os.path.join(snap, "data", "cache")))
        shutil.rmtree(self.data)
        os.makedirs(self.data)
        self.write("shared_prefs/p.xml", "fresh")
        self.cli("5602", "restore", "Logged in")
        with open(os.path.join(self.data, "shared_prefs", "p.xml")) as f:
            self.assertEqual(f.read(), "logged-in")
        self.assertTrue(os.path.isdir(os.path.join(self.data, "cache")))
        self.assertFalse(os.path.exists(self.data + ".asim-restore"))
        self.relaunch.assert_not_called()

    def test_running_app_is_stopped_and_relaunched(self):
        self.running_package.return_value = self.PKG
        self.cli("5602", "save", "s1")
        self.stop_app.assert_called_once()
        self.relaunch.assert_called_once()
        self.cli("5602", "restore", "s1", "--no-launch")
        self.assertEqual(self.relaunch.call_count, 1)

    def test_list_rename_delete_and_guards(self):
        self.cli("5602", "save", "one")
        with self.assertRaises(SystemExit):
            self.cli("5602", "save", "one")
        self.cli("5602", "save", "one", "--force")
        for bad in ("../x", "a/b", " lead", ""):
            with self.assertRaises(SystemExit):
                self.asim.check_snap_name(bad)
        self.cli("rename", "one", "two")
        listed = json.loads(self.cli("list", "--json"))
        self.assertEqual([(m["name"], m["package"]) for m in listed], [("two", self.PKG)])
        self.cli("delete", "two")
        self.assertEqual(json.loads(self.cli("list", "--json")), [])
        with self.assertRaises(SystemExit):
            self.cli("5602", "restore", "two")

    def test_restore_needs_the_app_installed(self):
        self.cli("5602", "save", "s")
        self.info["packageName"] = "other"
        self.write_info()
        with self.assertRaises(SystemExit):
            self.cli("5602", "restore", "s")

    def test_failed_copy_leaves_no_staging_dir(self):
        self.cli("5602", "save", "s")
        real = self.asim.copy_tree
        calls = []

        def flaky(src, dst):
            calls.append(dst)
            if len(calls) == 2:
                raise OSError("disk full")
            return real(src, dst)
        with mock.patch.object(self.asim, "copy_tree", flaky), self.assertRaises(OSError):
            self.cli("5602", "restore", "s", "--no-launch")
        for d in (self.data, self.de):
            self.assertFalse(os.path.exists(d + ".asim-restore"), d)


class ReviewFixTests(TmpHomeCase):
    def test_old_dsim_state_dir_moves_once(self):
        write(os.path.join(self.asim.OLD_STATE_DIR, "5600.pid"), "1")
        self.asim.migrate_state_dir()
        self.assertTrue(os.path.exists(os.path.join(self.asim.STATE_DIR, "5600.pid")))
        self.assertFalse(os.path.exists(self.asim.OLD_STATE_DIR))
        os.makedirs(self.asim.OLD_STATE_DIR)
        self.asim.migrate_state_dir()  # new dir exists: leave both alone
        self.assertTrue(os.path.isdir(self.asim.OLD_STATE_DIR))

    def test_read_pid_requires_supervisor_command_line(self):
        os.makedirs(self.asim.STATE_DIR)
        write(self.asim.pidfile(5602), str(os.getpid()))

        def ps(out):
            return mock.Mock(stdout=out)
        with mock.patch.object(self.asim.subprocess, "run", return_value=ps("/bin/vim notes.txt\n")):
            self.assertIsNone(self.asim.read_pid(5602))
        with mock.patch.object(self.asim.subprocess, "run", return_value=ps("python3 asim _supervise 5604 x\n")):
            self.assertIsNone(self.asim.read_pid(5602))
        with mock.patch.object(self.asim.subprocess, "run",
                               return_value=ps("python3 /x/asim _supervise 5602 android adbd\n")):
            self.assertEqual(self.asim.read_pid(5602), os.getpid())

    def test_all_skips_studio_port(self):
        stopped = []
        with mock.patch.object(self.asim, "known_ports", return_value=[5600, 5602]), \
                mock.patch.object(self.asim, "stop", side_effect=stopped.append), \
                mock.patch.object(self.asim, "stop_app", side_effect=lambda p: stopped.append(("app", p)) or True), \
                contextlib.redirect_stdout(io.StringIO()):
            self.asim.main(["stop", "--all"])
            self.asim.main(["stop-app", "--all"])
            self.assertEqual(stopped, [5602, ("app", 5602)])
            self.asim.main(["stop", "5600"])
        self.assertEqual(stopped[-1], 5600)

    def test_port_like(self):
        for ok in ("5600", "5602", "5698", "127.0.0.1:5602", "dev5602"):
            self.assertTrue(self.asim.port_like(ok), ok)
        for bad in ("1000", "2000", "540", "56000", "dev.foo.app", "devx", "com.a.b", "abc", "-5"):
            self.assertFalse(self.asim.port_like(bad), bad)

    def test_remove_block_without_block_is_unchanged(self):
        for text in ("", "no trailing newline", "a\n\n\n", "# x\n\nkeep\n\n"):
            self.assertEqual(self.asim.remove_block(text), text)

    def test_orphan_begin_marker_does_not_swallow_user_text(self):
        b = self.asim.BEGIN
        text = f"{b}\nold orphan\nUSER TEXT\n\n" + self.asim.upsert_block("", "note\n")
        out = self.asim.remove_block(text)
        self.assertIn("USER TEXT", out)
        self.assertNotIn("note", out)

    def test_rejected_am_args_uses_latest_launch_only(self):
        bad = 'droidsim-ctl: request: am ["start", "-n", "a/.M", "--splashscreen-show-icon"]\n' \
              'droidsim-ctl: request: quit\n'
        good = 'droidsim-ctl: request: am ["start", "-n", "a/.M"]\n'
        path = os.path.join(self.home, "a.log")
        write(path, bad + good + "droidsim-ctl: request: quit\n")
        self.assertIsNone(self.asim.rejected_am_args(path))
        write(path, good + bad)
        self.assertEqual(self.asim.rejected_am_args(path), ["start", "-n", "a/.M"])

    def test_route_errors_are_clean(self):
        gpx = os.path.join(self.home, "bad.gpx")
        write(gpx, "<gpx><trkpt")
        one = os.path.join(self.home, "one.gpx")
        write(one, '<gpx><trkpt lat="1" lon="2"/></gpx>')
        for argv in (["1,2"], [one], [gpx], [os.path.join(self.home, "missing.gpx")],
                     ["1,2;3,4", "--speed"], ["1,2;3,4", "--speed", "fast"], ["1,2;3,4", "--speed", "0"]):
            with mock.patch.object(self.asim, "set_setting"), \
                    contextlib.redirect_stderr(io.StringIO()) as err:
                with self.assertRaises(SystemExit, msg=argv):
                    self.asim.cmd_location(5602, ["route", *argv])
            self.assertIn("asim: location route", err.getvalue(), argv)

    def test_wait_and_deploy_argument_errors_are_clean(self):
        for argv in (["wait", "5602", "Hello", "1.2.3"], ["deploy", "5602", "a.apk", "--activity"]):
            with contextlib.redirect_stderr(io.StringIO()) as err:
                with self.assertRaises(SystemExit, msg=argv):
                    self.asim.main(argv)
            self.assertIn("asim: ", err.getvalue())
            self.assertNotIn("Traceback", err.getvalue())

    def test_ctl_timeout_and_socket_errors_raise_sockerror(self):
        s = mock.Mock()
        s.recv.side_effect = socket.timeout()
        with mock.patch.object(self.asim.socket, "socket", return_value=s):
            with self.assertRaises(self.asim.SockError):
                self.asim.ctl(5602, "ping", timeout=1)
        s.recv.side_effect = ConnectionResetError("reset")
        with mock.patch.object(self.asim.socket, "socket", return_value=s):
            with self.assertRaises(self.asim.SockError):
                self.asim.ctl(5602, "ping")

    def test_state_has_sensors_text_or_null(self):
        def fake(raw):
            def ctl(port, line, timeout=15):
                if line == "sensor list":
                    if raw is None:
                        raise self.asim.SockError("boom")
                    return raw
                if line == "night":
                    return b"Night mode: no"
                raise self.asim.SockError("x")
            return ctl
        for raw, want in ((b"accelerometer 0 9.8 0\n", "accelerometer 0 9.8 0\n"), (None, None)):
            with mock.patch.object(self.asim, "app_running", return_value=True), \
                    mock.patch.object(self.asim, "read_pid", return_value=1), \
                    mock.patch.object(self.asim, "ctl", fake(raw)):
                self.assertEqual(self.asim.device_state(5602)["live"]["sensors"], want)

    def test_running_activity(self):
        with mock.patch.object(self.asim, "ctl_json",
                               return_value={"windows": [{}, {"activity": "a.b/.Main"}]}):
            self.assertEqual(self.asim.running_activity(5602), "a.b/.Main")
            self.assertEqual(self.asim.running_package(5602), "a.b")
        with mock.patch.object(self.asim, "ctl_json", side_effect=self.asim.SockError("x")):
            self.assertIsNone(self.asim.running_activity(5602))


class SetupRemoveSkillTests(SetupBase):
    def test_remove_still_removes_claude_skill_when_file_has_no_block(self):
        os.makedirs(self.p(".claude"))
        self.assertEqual(self.run_asim("setup").returncode, 0)
        skill = self.p(".claude", "skills", "asim")
        self.assertTrue(os.path.isdir(skill))
        write(self.p(".claude", "CLAUDE.md"), "# mine\n")  # block already gone
        self.assertEqual(self.run_asim("setup", "--remove").returncode, 0)
        self.assertFalse(os.path.exists(skill))
        with open(self.p(".claude", "CLAUDE.md")) as f:
            self.assertEqual(f.read(), "# mine\n")


if __name__ == "__main__":
    unittest.main()
