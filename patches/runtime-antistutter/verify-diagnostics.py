"""Focused acceptance-verifier regression checks; no game launches or production writes."""

import gzip
from argparse import Namespace
import json
from pathlib import Path
import runpy
import struct
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
VERIFY = runpy.run_path(str(ROOT / "scripts/verify-v136.py"))


class AcceptanceDiagnostics(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="verifier-fixture-", dir=Path(__file__).parent)
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.game = self.root / "instance/game"
        (self.game / "logs").mkdir(parents=True)
        (self.game / "config").mkdir()
        self.summary = dict(launcher_to_menu_ms=119999, launcher_exit=0)
        self.save_summary()
        self.log = ("[12:00:00] [Client thread/INFO] [enderio]: Added 1083 alloy smelter recipes to JEI\n"
                    "[12:00:01] [Client thread/INFO] [stellar_core]: Stitched 47472 texture sprites (cached + 0 extra), cache state: AVAILABLE, took 200ms.\n"
                    "[12:00:02] [Client thread/INFO] [stellar_core]: Stitched 21 texture sprites, cache state: UNAVAILABLE, took 1ms.\n")
        (self.root / "latest.log").write_text(self.log, encoding="utf-8")
        (self.game / "logs/cleanmix.log").write_text("[12:00:00] [main/INFO] [CleanMix]: ready\n", encoding="utf-8")
        (self.game / "crafttweaker.log").write_text("[INITIALIZATION][CLIENT][INFO] Scripts loaded\n", encoding="utf-8")
        payload = struct.pack(">4s5I", b"SCS1", 1, 0, 0, 420, 0)
        for number in range(420):
            name = f"chisel:stone-{number}-ctm".encode()
            payload += struct.pack(">H", len(name)) + name + b"\0" * 13
        (self.game / "config/stellarcore_stitcher_cache_vanilla.dat").write_bytes(gzip.compress(payload))

    def save_summary(self):
        (self.root / "menu-jfr-summary.json").write_text(json.dumps(self.summary), encoding="utf-8")

    def verify(self, **kwargs):
        return VERIFY["verify_logs"](self.root, **kwargs)

    def test_clean_menu_and_strict_timing_boundary(self):
        self.assertTrue(self.verify()["passed"])
        self.summary["launcher_to_menu_ms"] = 120000
        self.save_summary()
        self.assertIn("launcher_to_menu_ms", self.verify()["failed_checks"])

    def test_missing_evidence_and_non_json_numbers_fail_closed(self):
        (self.root / "menu-jfr-summary.json").write_text('{"launcher_to_menu_ms":NaN}', encoding="utf-8")
        report = self.verify()
        self.assertIn("summary_json", report["failed_checks"])
        self.assertIn("launcher_to_menu_ms", report["failed_checks"])
        (self.game / "crafttweaker.log").unlink()
        self.assertIn("crafttweaker_log_evidence", self.verify()["failed_checks"])

    def test_signature_notice_and_zero_errors(self):
        notice = ("[12:00:03] [Client thread/ERROR] [FML]: The mod sample is expecting signature abc "
                  "for source sample.jar, however there is no signature matching that description\n")
        (self.root / "latest.log").write_text(self.log + notice, encoding="utf-8")
        (self.root / "client.log").write_text(notice, encoding="utf-8")
        report = self.verify()
        self.assertTrue(report["passed"])
        self.assertEqual(report["error_counts"]["forge_signature_notice"], 1)
        self.assertIn("zero_errors", self.verify(zero_errors=True)["failed_checks"])

    def test_alias_logger_mirror_and_stderr_trace(self):
        full = "[12:00:03] [Client thread/ERROR] [net.minecraft.foo.Manager]: real failure\n"
        short = "[12:00:03] [Client thread/ERROR] [minecraft/Manager]: real failure\n"
        trace = ("[12:00:04] [Client thread/INFO] [STDERR]: java.lang.IllegalStateException: bad\n"
                 "[12:00:04] [Client thread/INFO] [STDERR]: \tat mod.Task.run(Task.java:1)\n")
        caught = ("[12:00:05] [Client thread/TRACE] [CleanMix]: Catching java.lang.ClassNotFoundException: optional\n"
                  "java.lang.ClassNotFoundException: optional\n\tat loader.Task.run(Task.java:1)\n")
        (self.root / "latest.log").write_text(self.log + full + trace + caught, encoding="utf-8")
        (self.root / "client.log").write_text(short + short + trace, encoding="utf-8")
        report = self.verify()
        self.assertEqual(report["error_counts"], {"runtime_error": 2, "stderr_stack_trace": 1})
        stderr = next(e for e in report["error_events"] if e["category"] == "stderr_stack_trace")
        self.assertEqual(len(stderr["record"]), 2)
        self.assertIn("runtime_errors", report["failed_checks"])

    def test_machine_failures_and_incomplete_smoke(self):
        path = self.game / "mixed-factory-results.txt"
        path.write_text("menu_to_player_ms=10 framebuffer=1920x1080\nMACHINE tech-core/a FAIL requested case produced no result\nSUITES_FINISHED\nEND\n", encoding="utf-8")
        self.assertIn("smoke_suite", self.verify()["failed_checks"])
        path.write_text("MACHINE tech-core/a PASS produced=1\nSUITES_FINISHED\nEND\n", encoding="utf-8")
        self.assertTrue(self.verify(require_smoke=True)["passed"])
        path.write_text("menu framebuffer=1920x1080 cap=60\n", encoding="utf-8")
        self.assertIn("smoke_suite", self.verify(require_smoke=True)["failed_checks"])

    def test_crafttweaker_and_native_crash_gates(self):
        (self.game / "crafttweaker.log").write_text("[INITIALIZATION][CLIENT][ERROR] bad script\n[INITIALIZATION][CLIENT][WARNING] warning\n", encoding="utf-8")
        (self.game / "hs_err_pid123.log").write_text("native crash", encoding="utf-8")
        report = self.verify()
        for name in ("crafttweaker_errors", "crafttweaker_warnings", "crash_reports"):
            self.assertIn(name, report["failed_checks"])

    def qa_args(self, menu):
        return Namespace(install=ROOT, staging_dir=self.root / "staged", world=None,
                         run_menu_qa=menu, run_smoke_qa=not menu, suite="technical-coverage",
                         case=[], jdk=None, profile="low60", visible_window=True,
                         timeout=600, zero_errors=False)

    def test_qa_selector_and_existing_directory_fail_before_copy(self):
        args = self.qa_args(False)
        args.case = ["tech-core/other-suite"]
        with self.assertRaisesRegex(ValueError, "Every --case"):
            VERIFY["run_qa"](args)
        self.assertFalse(args.staging_dir.exists())
        args.case = []
        args.staging_dir = self.root
        with self.assertRaisesRegex(ValueError, "new staging"):
            VERIFY["run_qa"](args)

    def test_qa_launch_wiring_and_automatic_verification_without_game(self):
        import shutil
        launches = []
        for menu in (True, False):
            args = self.qa_args(menu)
            args.staging_dir = self.root / ("menu-stage" if menu else "smoke-stage")

            def copy_instance(install, output, world, probe):
                game = output / "instance/game"
                shutil.copytree(self.game, game)
                shutil.copy2(self.root / "latest.log", output / "latest.log")
                marker = "menu framebuffer=1920x1080 cap=60\n"
                if not menu:
                    marker += "MACHINE technical-coverage/a PASS produced=1\nSUITES_FINISHED\nEND\n"
                (game / "mixed-factory-results.txt").write_text(marker, encoding="utf-8")
                return game

            class Process:
                returncode = 0
                pid = 123456789

                def __init__(self, launch, **kwargs):
                    self.polls = 0
                    launches.append((launch, kwargs))

                def poll(self):
                    self.polls += 1
                    return None if self.polls == 1 else 0

            helper = dict(full_jdk=lambda *unused: self.root / "jdk/bin",
                          inputs=lambda *unused: None, copy_instance=copy_instance)
            with patch.object(VERIFY["runpy"], "run_path", return_value=helper), \
                    patch.object(VERIFY["shutil"], "which", return_value="C:/fake/pwsh.exe"), \
                    patch.object(VERIFY["subprocess"], "run") as build_command, \
                    patch.object(VERIFY["subprocess"], "Popen", Process), \
                    patch.object(VERIFY["time"], "sleep"):
                report = VERIFY["run_qa"](args)
            self.assertTrue(report["passed"], report["failed_checks"])
            self.assertTrue(build_command.call_args.kwargs["check"])
            launch, options = launches[-1]
            self.assertIn("-Wait", launch)
            self.assertIn("-VisibleWindow", launch)
            self.assertIn(str(args.staging_dir / "scripts/launch-greedycraft-112.ps1"), launch)
            self.assertEqual(options["env"]["GC112_QA_MENU_ONLY"], "1" if menu else "0")
            self.assertTrue((args.staging_dir / "menu-jfr-summary.json").is_file())


if __name__ == "__main__":
    unittest.main(verbosity=2)
