import tempfile
import unittest
from pathlib import Path

import log_audit


class LogAuditTests(unittest.TestCase):
    def test_recursive_log4j_appender_always_fails(self):
        lines = [
            "[client-test] START chat-warnings",
            "2026-12-14 08:15:47,314 battlemusic-regular ERROR Recursive call to appender DebugFile",
            "[08:15:47] [battlemusic-regular/WARN] (BattleMusic) [regular] playback error for /tmp/regular.ogg",
            "java.lang.IllegalArgumentException: Simulated unavailable sound output",
            "\tat me.lemon553311.battlemusic.clienttest.ClientAudio.newLine(ClientAudio.java:44)",
            "[client-test] chat-warnings\tPASS\t1000\tok",
        ]
        report = log_audit.AuditReport(target="1.16.5-forge", kind="client")
        log_audit.scan_log_lines(lines, "runner.log", report, is_client_test=True)
        self.assertFalse(report.ok)
        self.assertEqual([f.rule for f in report.unexpected_errors], ["recursive-log4j-appender"])
        self.assertGreaterEqual(len(report.expected_failure_injections), 2)

    def test_simulated_audio_failure_only_allowlisted_in_chat_warnings_scenario(self):
        outside = [
            "[client-test] START pvp",
            "[08:15:47] [battlemusic-regular/ERROR] (BattleMusic) Unexpected error",
            "java.lang.IllegalArgumentException: Simulated unavailable sound output",
            "[client-test] pvp\tPASS\t1000\tok",
        ]
        report = log_audit.AuditReport(target="26.3-fabric", kind="client")
        log_audit.scan_log_lines(outside, "runner.log", report, is_client_test=True)
        self.assertFalse(report.ok)
        self.assertEqual(len(report.unexpected_errors), 1)
        self.assertEqual(len(report.expected_failure_injections), 0)

    def test_cloth_config_onlyin_is_upstream_while_battlemusic_onlyin_fails(self):
        lines = [
            "[08:16:43] [modloading-worker-0/ERROR] [ne.ne.ne.co.OnlyInWarningsHandler/]: The mod cloth_config uses the @OnlyIn annotation; ...",
            "[08:16:43] [modloading-worker-0/ERROR] [ne.ne.ne.co.OnlyInWarningsHandler/]: @OnlyIn used on class me.shedaniel.clothconfig2.gui.ClothConfigScreen",
            "[14Dec2026 10:39:50.949] [modloading-worker-0/ERROR] [net.neoforged.neoforge.common.OnlyInWarningsHandler/]: @OnlyIn used on class me.shedaniel.clothconfig2.gui.ClothConfigScreen",
            "[08:16:43] [modloading-worker-0/ERROR] [ne.ne.ne.co.OnlyInWarningsHandler/]: @OnlyIn used on class me.lemon553311.battlemusic.BattleMusicNeoForge",
        ]
        report = log_audit.AuditReport(target="1.21.8-neoforge", kind="client")
        log_audit.scan_log_lines(lines, "runner.log", report, is_client_test=True)
        self.assertEqual(len(report.upstream_issues), 3)
        self.assertEqual(len(report.unexpected_errors), 1)
        self.assertFalse(report.ok)

    def test_gl_error_cursor_allowlisted_but_other_gl_errors_fail(self):
        cursor_ok = [
            "[08:19:50] [Render thread/ERROR] (Minecraft) ########## GL ERROR ##########",
            "[08:19:50] [Render thread/ERROR] (Minecraft) @ Render",
            "[08:19:50] [Render thread/ERROR] (Minecraft) 65547: X11: Standard cursor shape unavailable",
        ]
        report_ok = log_audit.AuditReport(target="26.2-fabric", kind="client")
        log_audit.scan_log_lines(cursor_ok, "runner.log", report_ok, is_client_test=True)
        self.assertTrue(report_ok.ok)
        self.assertEqual(len(report_ok.ci_environment_limitations), 2)

        real_gl_err = [
            "[08:19:50] [Render thread/ERROR] (Minecraft) ########## GL ERROR ##########",
            "[08:19:50] [Render thread/ERROR] (Minecraft) @ Render",
            "[08:19:50] [Render thread/ERROR] (Minecraft) 1282: Invalid operation",
        ]
        report_fail = log_audit.AuditReport(target="26.2-fabric", kind="client")
        log_audit.scan_log_lines(real_gl_err, "runner.log", report_fail, is_client_test=True)
        self.assertFalse(report_fail.ok)
        self.assertEqual(len(report_fail.unexpected_errors), 3)

    def test_crash_report_files_fail_client_audit(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "runner.log").write_text("[client-test] startup\tPASS\t10\tok\n", encoding="utf-8")
            run = root / "run-abc"
            (run / "client" / "crash-reports").mkdir(parents=True)
            (run / "client" / "crash-reports" / "crash-2026-12-14.txt").write_text("crash", encoding="utf-8")
            (run / "results.xml").write_text('<testsuite tests="1" failures="0" errors="0"/>', encoding="utf-8")
            report = log_audit.audit_client_dir("26.3-fabric", root)
            self.assertFalse(report.ok)
            self.assertEqual(len(report.crash_files), 1)

    def test_eof_exception_in_corrupted_config_chat_warnings_is_allowed(self):
        lines = [
            "2026-12-14T08:15:47.1000000Z [battle-music-client-tests/INFO] (Minecraft) [STDOUT]: [client-test] START chat-warnings",
            "2026-12-14T08:15:47.2506388Z com.google.gson.JsonSyntaxException: java.io.EOFException: End of input at line 1 column 8 path $.broken",
            "2026-12-14T08:15:47.2507420Z \tat com.google.gson.Gson.fromJson(Gson.java:897) ~[gson-2.8.0.jar:?]",
            "2026-12-14T08:15:47.2537263Z \tat net.fabricmc.devlaunchinjector.Main.main(Main.java:86) [dev-launch-injector-0.2.1+build.8.jar:?]",
            "2026-12-14T08:15:47.2537846Z Caused by: java.io.EOFException: End of input at line 1 column 8 path $.broken",
            "2026-12-14T08:15:47.2542354Z \t... 30 more",
            "2026-12-14T08:15:47.2543189Z [client-test] chat-warnings\tPASS\t10\tok",
        ]
        report = log_audit.AuditReport(target="26.3-fabric", kind="client")
        log_audit.scan_log_lines(lines, "runner.log", report, is_client_test=True)
        self.assertTrue(report.ok)
        self.assertGreaterEqual(len(report.expected_failure_injections), 1)

    def test_installed_audit_and_critical_failure_mode(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "1.21.8-neoforge"
            run = root / "run-123"
            (run / "run" / "logs").mkdir(parents=True)
            (run / "passed.txt").write_text("ok", encoding="utf-8")
            (run / "launch.log").write_text(
                "[08:16:43] [Render thread/INFO] (Minecraft) Failed to verify authentication\n"
                "[08:16:43] [modloading-worker-0/ERROR] [ne.ne.ne.co.OnlyInWarningsHandler/]: The mod cloth_config uses the @OnlyIn annotation\n",
                encoding="utf-8",
            )
            report = log_audit.audit_installed_dir("1.21.8-neoforge-21.8.27", root)
            self.assertTrue(report.ok)
            self.assertFalse(log_audit._has_critical_failure(report))
            self.assertEqual(len(report.upstream_issues), 1)

            (run / "launch.log").write_text(
                "[08:16:43] [Render thread/ERROR] [BattleMusic/]: Fatal audio failure\n",
                encoding="utf-8",
            )
            bad = log_audit.audit_installed_dir("1.21.8-neoforge-21.8.27", root)
            self.assertTrue(log_audit._has_critical_failure(bad))

    def test_installed_gate_rejects_unclassified_errors_after_startup(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "passed.txt").write_text("ok")
            (root / "latest.log").write_text(
                "[12:34:56] [Render thread/ERROR] [minecraft/SoundEngine]: Failed to load a custom sound resource\n"
            )
            report = log_audit.audit_installed_dir("1.21.8-fabric", root)
            self.assertFalse(report.ok)
            self.assertEqual(["unclassified-runtime-error"], [f.rule for f in report.unexpected_errors])

    def test_user_properties_401_stack_and_standalone_caused_by_failure(self):
        lines = [
            "[10:26:41] [Download-2/ERROR] (Minecraft) Failed to fetch user properties",
            "com.mojang.authlib.exceptions.InvalidCredentialsException: Status: 401",
            "\tat knot//com.mojang.authlib.minecraft.client.MinecraftClient.read(MinecraftClient.java:147)",
            "Caused by: MinecraftClientHttpException[type=HTTP_ERROR, status=401, response=ErrorResponse[path=/player/attributes, error=null, errorMessage=null, details=null]]",
            "\tat knot//com.mojang.authlib.minecraft.client.MinecraftClient.buildHttpException(MinecraftClient.java:170)",
            "\t... 5 more",
        ]
        report = log_audit.AuditReport(target="26.3-fabric", kind="client")
        log_audit.scan_log_lines(lines, "latest.log", report, is_client_test=True)
        self.assertTrue(report.ok)
        self.assertEqual(len(report.ci_environment_limitations), 1)

        standalone = [
            "Caused by: MinecraftClientHttpException[type=HTTP_ERROR, status=500, response=ErrorResponse[path=/unexpected, error=null, errorMessage=null, details=null]]",
        ]
        bad = log_audit.AuditReport(target="26.3-fabric", kind="client")
        log_audit.scan_log_lines(standalone, "latest.log", bad, is_client_test=True)
        self.assertFalse(bad.ok)

    def test_signaling_401_and_gradle_retry_boundary(self):
        signaling_lines = [
            "[11:58:04] [Signaling/WARN] (Minecraft) Signaling authentication rejected; reconnect disabled for this service",
            "java.util.concurrent.CompletionException: MinecraftClientHttpException[type=HTTP_ERROR, status=401, response=null]",
            "\tat java.base/java.util.concurrent.CompletableFuture.wrapInCompletionException(CompletableFuture.java:323)",
            "Caused by: MinecraftClientHttpException[type=HTTP_ERROR, status=401, response=null]",
            "\tat knot//com.mojang.authlib.services.signaling.MinecraftServicesSignalingService.lambda$fetchConfiguration$2(MinecraftServicesSignalingService.java:332)",
            "\t... 8 more",
        ]
        sig_report = log_audit.AuditReport(target="26.4-fabric", kind="client")
        log_audit.scan_log_lines(signaling_lines, "latest.log", sig_report, is_client_test=True)
        self.assertTrue(sig_report.ok)
        self.assertEqual([f.rule for f in sig_report.ci_environment_limitations], ["offline-signaling"])

        retry_lines = [
            "Caused by: net.fabricmc.loom.util.download.DownloadException: Failed to download https://resources.download.minecraft.net/f0/test",
            "::warning::Gradle dependency or asset download failed. Retrying in 10 seconds.",
            "> Task :1.18.2-fabric:runClient",
        ]
        retried = log_audit.AuditReport(target="1.18.2-fabric", kind="client")
        log_audit.scan_log_lines(retry_lines, "runner.log", retried, is_client_test=True)
        self.assertTrue(retried.ok)
        self.assertEqual([f.rule for f in retried.ci_environment_limitations], ["gradle-transient-retry"])

        unretried = [
            "::warning::Gradle dependency or asset download failed. Retrying in 10 seconds.",
            "Caused by: net.fabricmc.loom.util.download.DownloadException: Failed to download https://resources.download.minecraft.net/f0/test",
        ]
        failed_after = log_audit.AuditReport(target="1.18.2-fabric", kind="client")
        log_audit.scan_log_lines(unretried, "runner.log", failed_after, is_client_test=True)
        self.assertFalse(failed_after.ok)

        critical_before_retry = [
            "Dependency verification failed for configuration ':1.18.2-fabric:compileClasspath'",
            "::warning::Gradle dependency or asset download failed. Retrying in 10 seconds.",
        ]
        crit = log_audit.AuditReport(target="1.18.2-fabric", kind="client")
        log_audit.scan_log_lines(critical_before_retry, "runner.log", crit, is_client_test=True)
        self.assertFalse(crit.ok)
        self.assertEqual([f.rule for f in crit.unexpected_errors], ["gradle-verification-failure"])

    def test_headless_openal_stop_is_allowlisted_but_other_sound_errors_fail(self):
        ok_lines = [
            "[client-test] START seek-and-disconnect",
            "[19:18:04] [Sound engine/ERROR] (Minecraft) Stop: Invalid name parameter.",
            "[19:18:04] [Sound engine/ERROR] (com.mojang.blaze3d.audio.OpenAlUtil) Stop: Invalid name parameter.",
            "[21:02:41] [Sound engine/ERROR] [com.mojang.blaze3d.audio.OpenAlUtil/]: Stop: Invalid name parameter.",
            "[21:02:41] [Sound engine/ERROR] [mojang/OpenAlUtil]: Stop: Invalid name parameter.",
            "[client-test] seek-and-disconnect\tPASS\t500\tok",
        ]
        ok_report = log_audit.AuditReport(target="1.16.5-forge", kind="client")
        log_audit.scan_log_lines(ok_lines, "latest.log", ok_report, is_client_test=True)
        self.assertTrue(ok_report.ok)
        self.assertEqual([f.rule for f in ok_report.ci_environment_limitations], ["headless-openal-stop"] * 4)

        bad_lines = [
            "[19:18:04] [Sound engine/ERROR] (Minecraft) Fatal OpenAL device failure",
        ]
        bad_report = log_audit.AuditReport(target="1.16.5-forge", kind="client")
        log_audit.scan_log_lines(bad_lines, "latest.log", bad_report, is_client_test=True)
        self.assertFalse(bad_report.ok)
        self.assertEqual([f.rule for f in bad_report.unexpected_errors], ["unclassified-runtime-error"])

    def test_runner_log_skips_rendered_audit_summary_block(self):
        lines = [
            "[19:18:04] [Sound engine/ERROR] (Minecraft) Fatal audio failure",
            "RuntimeError: ## CI Runtime & Diagnostic Audit",
            "",
            "| Target | Type | Unexpected Errors |",
            "| --- | --- | ---: |",
            "| `1.16.5-forge` | `client` | 1 |",
            "",
            "### Unexpected Runtime Errors (Fail CI)",
            "",
            "- `1.16.5-forge` (`unclassified-runtime-error` in `client/logs/latest.log:10`, scenario `pvp`): `[19:18:04] [Sound engine/ERROR] (Minecraft) Fatal audio failure`",
        ]
        report = log_audit.AuditReport(target="1.16.5-forge", kind="client")
        log_audit.scan_log_lines(lines, "runner.log", report, is_client_test=True)
        self.assertFalse(report.ok)
        self.assertEqual(len(report.unexpected_errors), 1)
        self.assertEqual(report.unexpected_errors[0].line_no, 1)

    def test_offline_profile_properties_html_503_is_allowlisted_while_standalone_json_fails(self):
        html_lines = [
            "[20:34:59] [Download-1/WARN] (Minecraft) Couldn't look up profile properties for c0f25d98-743c-364e-a2cd-82567612d750",
            "com.mojang.authlib.exceptions.MinecraftClientException: Failed to read value <!DOCTYPE html PUBLIC '-//W3C//DTD XHTML 1.0 Transitional//EN'>",
            "<html xmlns='http://www.w3.org/1999/xhtml'>",
            "<head><title>Service unavailable</title></head>",
            "<body>Service unavailable</body>",
            "</html>",
            "",
            "\tat knot/com.mojang.authlib.minecraft.client.ObjectMapper.readValue(ObjectMapper.java:32)",
            "Caused by: com.google.gson.JsonSyntaxException: java.lang.IllegalStateException: Expected BEGIN_OBJECT but was STRING at line 1 column 1 path $",
            "\tat knot/com.google.gson.Gson.fromJson(Gson.java:1227)",
            "\t... 9 more",
            "[20:35:00] [Render thread/INFO] (Minecraft) Backend library: LWJGL version 3.3.3-snapshot",
        ]
        ok_report = log_audit.AuditReport(target="1.21.1-fabric", kind="client")
        log_audit.scan_log_lines(html_lines, "latest.log", ok_report, is_client_test=True)
        self.assertTrue(ok_report.ok)
        self.assertEqual([f.rule for f in ok_report.ci_environment_limitations], ["offline-realms"])

        standalone_json_error = [
            "Caused by: com.google.gson.JsonSyntaxException: java.lang.IllegalStateException: Expected BEGIN_OBJECT but was STRING",
        ]
        bad_report = log_audit.AuditReport(target="1.21.1-fabric", kind="client")
        log_audit.scan_log_lines(standalone_json_error, "latest.log", bad_report, is_client_test=True)
        self.assertFalse(bad_report.ok)
        self.assertEqual([f.rule for f in bad_report.unexpected_errors], ["unclassified-runtime-error"])

    def test_single_line_ci_rule_does_not_swallow_following_exception(self):
        lines = [
            "(node:123) [DEP0005] DeprecationWarning: Buffer() is deprecated due to security and usability issues.",
            "Caused by: java.io.EOFException: unexpected end of stream",
        ]
        report = log_audit.AuditReport(target="26.4-fabric", kind="client")
        log_audit.scan_log_lines(lines, "runner.log", report, is_client_test=True)
        self.assertFalse(report.ok)
        self.assertEqual([f.rule for f in report.ci_environment_limitations], ["node-buffer-deprecation"])
        self.assertEqual([f.rule for f in report.unexpected_errors], ["unclassified-runtime-error"])


if __name__ == "__main__":
    unittest.main()
