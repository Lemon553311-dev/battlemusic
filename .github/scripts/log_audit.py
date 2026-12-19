#!/usr/bin/env python3
"""Classify runtime logs, crash artifacts, and diagnostics for Battle Music CI.

Distinguishes intentional failure-injection events (strictly scoped to the
test scenarios that trigger them), known runner/environment limitations,
documented upstream issues, warnings/verification gaps, and genuine unexpected
runtime errors or crashes. Fails closed when unexpected errors appear.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Iterable


TIMESTAMP_PREFIX_RE = re.compile(
    r"^(?:\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d+Z ?|\[\d{2}[A-Za-z]{3}\d{4} \d{2}:\d{2}:\d{2}\.\d+\] )"
)
SCENARIO_START_RE = re.compile(r"\[client-test\] START (\S+)")
SCENARIO_END_RE = re.compile(r"\[client-test\] (\S+)\t(PASS|FAIL)\t")
CRASH_HINT_NAMES = ("hs_err_pid", "replay_pid")

# Narrowly scoped intentional failure-injection patterns.
# Each entry requires the matching message to appear ONLY inside the named
# scenario(s) during client integration tests. Outside those scenarios (or in
# installed smoke tests), the same exception/warning is flagged as unexpected.
INTENTIONAL_TEST_SCOPED_RULES: tuple[tuple[str, re.Pattern[str], frozenset[str], str], ...] = (
    (
        "simulated-audio-failure",
        re.compile(
            r"(?:"
            r"Simulated unavailable sound output"
            r"|\[(?:regular|heavy)\] playback error for "
            r"|at me\.lemon553311\.battlemusic\.clienttest\.ClientAudio\."
            r"|at me\.lemon553311\.battlemusic\.audio\.\$Proxy\d+\."
            r"|at me\.lemon553311\.battlemusic\.audio\.MusicChannel\."
            r"|at java\.lang\.Thread\.run\("
            r"|\.\.\. \d+ more"
            r")"
        ),
        frozenset({"chat-warnings"}),
        "Intentional simulated unavailable sound output test in chat-warnings",
    ),
    (
        "corrupted-config-recovery",
        re.compile(
            r"(?:"
            r"Failed to read config at "
            r"|JsonSyntaxException"
            r"|MalformedJsonException"
            r"|at com\.google\.gson\."
            r"|at me\.lemon553311\.battlemusic\.config\.BattleMusicConfig\."
            r"|at me\.lemon553311\.battlemusic\.clienttest\."
            r"|at java\.util\."
            r"|\.\.\. \d+ more"
            r")"
        ),
        frozenset({"chat-warnings"}),
        "Intentional damaged config recovery test in chat-warnings",
    ),
    (
        "invalid-vorbis-recovery",
        re.compile(r"could not be decoded as Ogg Vorbis", re.IGNORECASE),
        frozenset({"song-controls-and-recovery", "warning-files"}),
        "Intentional invalid Ogg Vorbis recovery test",
    ),
    (
        "invalid-warning-image",
        re.compile(r"Could not load warning image "),
        frozenset({"warning-files"}),
        "Intentional invalid warning image recovery test",
    ),
)

# Narrowly scoped upstream mod/loader issues verified not to break Battle Music.
# Any Battle Music class appearing in @OnlyIn warnings is NOT allowlisted here.
UPSTREAM_ISSUE_RULES: tuple[tuple[str, re.Pattern[str], str], ...] = (
    (
        "cloth-config-onlyin-neoforge-1.21.8",
        re.compile(
            r"\[(?:ne\.ne\.ne\.co\.|net\.neoforged\.neoforge\.common\.)OnlyInWarningsHandler/\]: "
            r"(?:The mod cloth_config uses the @OnlyIn annotation"
            r"|@OnlyIn used on (?:class|method|field) me\.shedaniel\.(?:clothconfig2|autoconfig|math)\.)"
        ),
        "Upstream Cloth Config v19 retains @OnlyIn annotations flagged by NeoForge 21.8 OnlyInWarningsHandler",
    ),
    (
        "loom-1.16.5-server-gui-console-appender",
        re.compile(
            r"(?:main ERROR Error processing element Queue \(\[Appenders: null\]\): CLASS_NOT_FOUND"
            r'|main ERROR Unable to locate appender "ServerGuiConsole" for logger config "root")'
        ),
        "Architectury Loom 1.16.5 log4j2.fabric.xml references Queue/ServerGuiConsole absent on 1.16.5 classpath",
    ),
)

# Harmless CI runner / unauthenticated offline client limitations.
CI_ENV_RULES: tuple[tuple[str, re.Pattern[str], str], ...] = (
    (
        "offline-profile-key",
        re.compile(
            r"(?:Failed to retrieve profile key pair"
            r"|Ignoring chat session from \S+ due to missing Services public key"
            r"|MinecraftClientHttpException\[type=HTTP_ERROR, status=401, response=ErrorResponse\[path=/player/certificates)"
        ),
        "Unauthenticated offline test client cannot fetch Mojang profile keys",
    ),
    (
        "offline-realms",
        re.compile(
            r"(?:Could not authorize you against Realms server"
            r"|Failed to fetch Realms feature flags"
            r"|Realms Notification Availability checker"
            r"|Couldn't connect to realms"
            r"|Couldn't look up profile properties for "
            r"|Failed to verify authentication"
            r"|Failed to fetch user properties)"
        ),
        "Unauthenticated offline test client cannot authenticate against Mojang/Realms",
    ),
    (
        "offline-signaling",
        re.compile(r"Signaling authentication rejected; reconnect disabled for this service"),
        "Unauthenticated offline test client cannot authenticate against Mojang signaling service",
    ),
    (
        "headless-vulkan-fallback",
        re.compile(
            r"(?:Failed to create backend Vulkan"
            r"|com\.mojang\.renderpearl\.api\.device\.BackendCreationException: No Vulkan capable devices)"
        ),
        "Headless CI runner lacks Vulkan GPU; OpenGL fallback succeeded",
    ),
    (
        "headless-x11-cursor-gl-error",
        re.compile(r"65547: X11: Standard cursor shape unavailable"),
        "Headless Xvfb display lacks X11 standard cursor theme",
    ),
    (
        "headless-alsa-rtkit",
        re.compile(r"(?:ALSA lib |org\.freedesktop\.RealtimeKit1|rtkit-daemon)"),
        "Headless runner lacks physical ALSA/RTKit services",
    ),
    (
        "headless-openal-stop",
        re.compile(
            r"\[Sound engine/ERROR\] "
            r"(?:\((?:Minecraft|com\.mojang\.blaze3d\.audio\.OpenAlUtil)\)|\[(?:[^\]]*[./])?OpenAlUtil/?\]:) "
            r"Stop: Invalid name parameter\."
        ),
        "Vanilla SoundEngine OpenAL channel stop race under headless null audio driver",
    ),
    (
        "forge-default-config-init",
        re.compile(
            r"\(ForgeConfigSpec\) (?:Configuration file .* is not correct\. Correcting"
            r"|Incorrect key .* was corrected from null to its default)"
        ),
        "Forge initial config default population on clean test directory",
    ),
    (
        "lwjgl-unsafe-deprecation",
        re.compile(
            r"(?:WARNING: A terminally deprecated method in sun\.misc\.Unsafe has been called"
            r"|WARNING: sun\.misc\.Unsafe::.* has been called by org\.lwjgl\.system\."
            r"|WARNING: Please consider reporting this to the maintainers of class org\.lwjgl\.system\."
            r"|WARNING: sun\.misc\.Unsafe::.* will be removed in a future release)"
        ),
        "Third-party LWJGL Unsafe warning on Java 21+",
    ),
    (
        "java8-obsolete-option",
        re.compile(r"warning: \[options\] (?:source|target|bootstrap) .*8.* obsolete|warning: \[options\] To suppress warnings about obsolete options"),
        "Legacy Java 8 target/source compatibility compiler warning",
    ),
    (
        "node-buffer-deprecation",
        re.compile(r"DeprecationWarning: Buffer\(\) is deprecated"),
        "GitHub Actions JavaScript runner tooling Buffer() deprecation",
    ),
)

MULTILINE_CI_ENV_RULES: frozenset[str] = frozenset({
    "offline-profile-key",
    "offline-realms",
    "offline-signaling",
    "headless-vulkan-fallback",
})

GRADLE_RETRY_BOUNDARY_RE = re.compile(
    r"^(?:##\[warning\]|::warning::)?Gradle dependency or asset download failed\. Retrying in \d+ seconds\."
)

DIAGNOSTIC_WARNING_RULES: tuple[tuple[str, re.Pattern[str], str], ...] = (
    (
        "neoforge-deprecated-logofile",
        re.compile(r"Mod battlemusic uses the deprecated `logoFile` property"),
        "NeoForge 26.3+ metadata logoFile deprecation",
    ),
    (
        "java-deprecated-api",
        re.compile(r"^Note: .*[/\\]battlemusic[/\\].* uses or overrides a deprecated API\."),
        "Javac deprecated API usage note",
    ),
    (
        "jdk-signature-gap",
        re.compile(r"##\[warning\]Input 'verify-signature' is enabled, but no signature URL was found"),
        "actions/setup-java missing signature URL warning",
    ),
)

# High-severity runtime errors that MUST fail CI regardless of process exit code.
CRITICAL_UNEXPECTED_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("recursive-log4j-appender", re.compile(r"\bERROR Recursive call to appender\b")),
    ("jvm-fatal-error", re.compile(r"A fatal error has been detected by the Java Runtime Environment")),
    ("out-of-memory-error", re.compile(r"\bjava\.lang\.OutOfMemoryError\b")),
    ("gradle-verification-failure", re.compile(r"Dependency verification failed for configuration")),
    ("github-error-annotation", re.compile(r"^##\[error\]")),
    ("battlemusic-runtime-error", re.compile(r"/(?:ERROR|FATAL)\] (?:\(BattleMusic\)|\[BattleMusic/?\]|\[battlemusic[^\]]*\])")),
)

GENERIC_ERROR_RE = re.compile(
    r"(?:"
    r"/(?:ERROR|FATAL)\]"
    r"|########## GL ERROR ##########"
    r"|\bException in thread "
    r"|\bCaused by: "
    r"|\[client-test\] \S+\tFAIL\t"
    r")"
)


@dataclass
class ClassifiedFinding:
    category: str
    rule: str
    source: str
    line_no: int
    scenario: str
    message: str


@dataclass
class AuditReport:
    target: str
    kind: str
    unexpected_errors: list[ClassifiedFinding] = field(default_factory=list)
    upstream_issues: list[ClassifiedFinding] = field(default_factory=list)
    expected_failure_injections: list[ClassifiedFinding] = field(default_factory=list)
    ci_environment_limitations: list[ClassifiedFinding] = field(default_factory=list)
    warnings_and_gaps: list[ClassifiedFinding] = field(default_factory=list)
    crash_files: list[str] = field(default_factory=list)
    junit_failures: list[str] = field(default_factory=list)

    @property
    def ok(self) -> bool:
        return not self.unexpected_errors and not self.crash_files and not self.junit_failures


def _strip_prefix(line: str) -> str:
    return TIMESTAMP_PREFIX_RE.sub("", line.rstrip("\r\n"))


def _is_gl_error_cursor_block(lines: list[str], idx: int) -> bool:
    """Only allowlist '########## GL ERROR ##########' when followed by X11 65547 cursor error."""
    window = "\n".join(_strip_prefix(l) for l in lines[idx : min(len(lines), idx + 5)])
    return "65547: X11: Standard cursor shape unavailable" in window


def _is_stack_line_for_expected_error(text: str) -> bool:
    stripped = text.lstrip()
    return (
        text.startswith("\tat ")
        or text.startswith("\t... ")
        or stripped.startswith("at ")
        or stripped.startswith("... ")
        or stripped.startswith("Caused by: ")
    )


def scan_log_lines(
    lines: list[str],
    source_name: str,
    report: AuditReport,
    *,
    is_client_test: bool,
) -> None:
    scenario = "<init>"
    in_expected_stack_scenario: str | None = None
    in_expected_ci_stack = False
    in_expected_ci_html = False
    expect_post_html_blank = False
    in_rendered_audit_block = False

    for idx, raw in enumerate(lines, start=1):
        text = _strip_prefix(raw)
        if source_name == "runner.log":
            if text in ("## CI Runtime & Diagnostic Audit", "RuntimeError: ## CI Runtime & Diagnostic Audit"):
                in_rendered_audit_block = True
                continue
            if in_rendered_audit_block:
                if (
                    not text
                    or text.startswith(("|", "#", "- ", "##["))
                ):
                    if text.startswith("##["):
                        in_rendered_audit_block = False
                    else:
                        continue
                else:
                    in_rendered_audit_block = False

        start_match = SCENARIO_START_RE.search(text)
        if start_match:
            scenario = start_match.group(1)
            in_expected_stack_scenario = None
            in_expected_ci_stack = False
            in_expected_ci_html = False
            expect_post_html_blank = False
        end_match = SCENARIO_END_RE.search(text)
        if end_match and end_match.group(2) == "PASS":
            scenario = "<post>"
            in_expected_stack_scenario = None
            in_expected_ci_stack = False
            in_expected_ci_html = False
            expect_post_html_blank = False

        # When gradle-with-retry.sh catches a transient download/asset error and retries,
        # clear earlier non-critical runner.log errors from the failed attempt while
        # preserving critical security/JVM/BattleMusic failures and all post-retry output.
        if (not is_client_test or source_name == "runner.log") and GRADLE_RETRY_BOUNDARY_RE.search(text):
            kept: list[ClassifiedFinding] = []
            cleared = 0
            for f in report.unexpected_errors:
                if f.source == source_name and f.rule == "unclassified-runtime-error":
                    cleared += 1
                else:
                    kept.append(f)
            report.unexpected_errors = kept
            report.ci_environment_limitations.append(
                ClassifiedFinding(
                    "ci_environment_limitations",
                    "gradle-transient-retry",
                    source_name,
                    idx,
                    scenario,
                    f"{text} (superseded {cleared} pre-retry transient error line(s))",
                )
            )
            in_expected_ci_stack = False
            in_expected_ci_html = False
            expect_post_html_blank = False
            in_expected_stack_scenario = None
            continue

        # 1. Critical fail-closed patterns never suppressed by allowlists.
        critical_hit = False
        for rule_id, pat in CRITICAL_UNEXPECTED_PATTERNS:
            if pat.search(text):
                report.unexpected_errors.append(
                    ClassifiedFinding("unexpected_errors", rule_id, source_name, idx, scenario, text)
                )
                critical_hit = True
                break
        if critical_hit:
            in_expected_stack_scenario = None
            in_expected_ci_stack = False
            in_expected_ci_html = False
            expect_post_html_blank = False
            continue

        # 2. Check intentional failure injections (ONLY inside matching client scenario).
        matched_intentional = False
        if is_client_test:
            for rule_id, pat, allowed_scenarios, _desc in INTENTIONAL_TEST_SCOPED_RULES:
                if scenario in allowed_scenarios and pat.search(text):
                    report.expected_failure_injections.append(
                        ClassifiedFinding("expected_failure_injections", rule_id, source_name, idx, scenario, text)
                    )
                    in_expected_stack_scenario = scenario
                    matched_intentional = True
                    break
            if not matched_intentional and in_expected_stack_scenario == scenario and _is_stack_line_for_expected_error(text):
                matched_intentional = True
        if matched_intentional:
            continue
        in_expected_stack_scenario = None

        # 3. Known upstream compatibility issues.
        matched_upstream = False
        for rule_id, pat, _desc in UPSTREAM_ISSUE_RULES:
            if pat.search(text):
                report.upstream_issues.append(
                    ClassifiedFinding("upstream_issues", rule_id, source_name, idx, scenario, text)
                )
                matched_upstream = True
                break
        if matched_upstream:
            in_expected_ci_stack = False
            in_expected_ci_html = False
            expect_post_html_blank = False
            continue

        # 4. Harmless CI runner limitations (including X11 cursor GL ERROR blocks).
        if "########## GL ERROR ##########" in text and _is_gl_error_cursor_block(lines, idx - 1):
            report.ci_environment_limitations.append(
                ClassifiedFinding("ci_environment_limitations", "headless-x11-cursor-gl-error", source_name, idx, scenario, text)
            )
            continue
        if "@ Render" in text and idx >= 2 and _is_gl_error_cursor_block(lines, max(0, idx - 2)):
            continue

        matched_ci = False
        for rule_id, pat, _desc in CI_ENV_RULES:
            if pat.search(text):
                report.ci_environment_limitations.append(
                    ClassifiedFinding("ci_environment_limitations", rule_id, source_name, idx, scenario, text)
                )
                matched_ci = True
                in_expected_ci_stack = rule_id in MULTILINE_CI_ENV_RULES
                in_expected_ci_html = False
                expect_post_html_blank = False
                break
        if not matched_ci and in_expected_ci_stack:
            if in_expected_ci_html:
                if re.match(r"^\[\d{2}:\d{2}:\d{2}\]\s+\[", text):
                    in_expected_ci_html = False
                else:
                    matched_ci = True
                    if "</html>" in text:
                        in_expected_ci_html = False
                        expect_post_html_blank = True
            elif expect_post_html_blank and not text:
                matched_ci = True
                expect_post_html_blank = False
            elif "com.mojang.authlib.exceptions.MinecraftClientException:" in text:
                expect_post_html_blank = False
                matched_ci = True
                if "<!DOCTYPE" in text or "<html" in text:
                    in_expected_ci_html = True
            elif (
                _is_stack_line_for_expected_error(text)
                or "EOFException" in text
                or "MinecraftClientHttpException" in text
                or "InvalidCredentialsException" in text
                or "AuthenticationException" in text
                or "CompletionException" in text
                or "SignedJWT" in text
                or "BackendCreationException" in text
            ):
                expect_post_html_blank = False
                matched_ci = True
        if matched_ci:
            continue
        in_expected_ci_stack = False
        in_expected_ci_html = False
        expect_post_html_blank = False

        # 5. Non-fatal warnings / verification gaps to surface in summary.
        matched_diag = False
        for rule_id, pat, _desc in DIAGNOSTIC_WARNING_RULES:
            if pat.search(text):
                report.warnings_and_gaps.append(
                    ClassifiedFinding("warnings_and_gaps", rule_id, source_name, idx, scenario, text)
                )
                matched_diag = True
                break
        if matched_diag:
            continue

        # 6. Any remaining error/fatal/fail indicator is an unexpected error.
        if GENERIC_ERROR_RE.search(text):
            report.unexpected_errors.append(
                ClassifiedFinding("unexpected_errors", "unclassified-runtime-error", source_name, idx, scenario, text)
            )


def _check_crash_files(root: Path, report: AuditReport) -> None:
    if not root.exists():
        return
    for path in sorted(root.rglob("*")):
        if not path.is_file():
            continue
        rel = path.relative_to(root).as_posix()
        if "/crash-reports/" in f"/{rel}" or path.name.startswith(CRASH_HINT_NAMES):
            report.crash_files.append(rel)


def _check_junit_xml(root: Path, report: AuditReport) -> None:
    for xml_path in sorted(root.rglob("results.xml")):
        try:
            tree = ET.parse(xml_path)
            suite = tree.getroot()
            tests = int(suite.attrib.get("tests", "0"))
            failures = int(suite.attrib.get("failures", "0"))
            errors = int(suite.attrib.get("errors", "0"))
            if tests <= 0 or failures > 0 or errors > 0:
                report.junit_failures.append(
                    f"{xml_path.name}: tests={tests}, failures={failures}, errors={errors}"
                )
        except Exception as exc:
            report.junit_failures.append(f"{xml_path.name}: invalid XML ({exc})")


def _dedup_findings(items: list[ClassifiedFinding]) -> list[ClassifiedFinding]:
    seen: set[tuple[str, str, str, str]] = set()
    out: list[ClassifiedFinding] = []
    for item in items:
        key = (item.category, item.rule, item.scenario, item.message)
        if key not in seen:
            seen.add(key)
            out.append(item)
    return out


def audit_client_dir(target: str, client_dir: Path, runner_log: Path | None = None) -> AuditReport:
    report = AuditReport(target=target, kind="client")
    _check_crash_files(client_dir, report)
    _check_junit_xml(client_dir, report)

    candidate_runner = runner_log
    if candidate_runner is None:
        if (client_dir / "runner.log").is_file():
            candidate_runner = client_dir / "runner.log"
        elif (client_dir.parent / "runner.log").is_file():
            candidate_runner = client_dir.parent / "runner.log"

    if candidate_runner is not None and candidate_runner.is_file():
        lines = candidate_runner.read_text(encoding="utf-8", errors="replace").splitlines()
        scan_log_lines(lines, candidate_runner.name, report, is_client_test=True)

    for latest in sorted(client_dir.rglob("latest.log")):
        if "/server/" in f"/{latest.as_posix()}":
            continue
        rel = latest.relative_to(client_dir).as_posix()
        lines = latest.read_text(encoding="utf-8", errors="replace").splitlines()
        scan_log_lines(lines, rel, report, is_client_test=True)

    for opp_log in sorted(client_dir.rglob("opponent.log")):
        rel = opp_log.relative_to(client_dir).as_posix()
        lines = opp_log.read_text(encoding="utf-8", errors="replace").splitlines()
        scan_log_lines(lines, rel, report, is_client_test=False)

    report.unexpected_errors = _dedup_findings(report.unexpected_errors)
    report.upstream_issues = _dedup_findings(report.upstream_issues)
    report.warnings_and_gaps = _dedup_findings(report.warnings_and_gaps)
    return report


def audit_installed_dir(target: str, installed_dir: Path) -> AuditReport:
    report = AuditReport(target=target, kind="installed")
    _check_crash_files(installed_dir, report)
    passed_markers = list(installed_dir.rglob("passed.txt"))
    if not passed_markers:
        report.junit_failures.append("missing passed.txt marker")

    logs: list[Path] = []
    for pat in ("launch.log", "latest.log"):
        logs.extend(sorted(installed_dir.rglob(pat)))
    for log_path in logs:
        rel = log_path.relative_to(installed_dir).as_posix()
        lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
        scan_log_lines(lines, rel, report, is_client_test=False)

    report.unexpected_errors = _dedup_findings(report.unexpected_errors)
    report.upstream_issues = _dedup_findings(report.upstream_issues)
    report.warnings_and_gaps = _dedup_findings(report.warnings_and_gaps)
    return report


def audit_log_file(target: str, kind: str, log_file: Path) -> AuditReport:
    report = AuditReport(target=target, kind=kind)
    lines = log_file.read_text(encoding="utf-8", errors="replace").splitlines()
    scan_log_lines(lines, log_file.name, report, is_client_test=(kind == "client"))
    return report


def _has_critical_failure(report: AuditReport) -> bool:
    if report.crash_files or report.junit_failures:
        return True
    return any(f.rule != "unclassified-runtime-error" for f in report.unexpected_errors)


def render_markdown_summary(reports: Iterable[AuditReport], *, compact_clean: bool = False) -> str:
    items = list(reports)
    clean_count = sum(
        1
        for r in items
        if r.ok and not r.upstream_issues and not r.warnings_and_gaps
    )
    notable = (
        [r for r in items if not r.ok or r.upstream_issues or r.warnings_and_gaps]
        if compact_clean and len(items) > 5
        else items
    )

    lines = ["## CI Runtime & Diagnostic Audit", ""]
    if compact_clean and len(items) > 5:
        lines.append(f"Audited **{len(items)}** targets/runs ({clean_count} clean, {len(notable)} with findings).")
        lines.append("")

    if notable:
        lines.append("| Target | Type | Unexpected Errors | Crash Files | Upstream Issues | Intentional Injections | Runner Env Noise | Diagnostics/Gaps |")
        lines.append("| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |")
        for r in notable:
            lines.append(
                f"| `{r.target}` | `{r.kind}` | {len(r.unexpected_errors) + len(r.junit_failures)} | "
                f"{len(r.crash_files)} | {len(r.upstream_issues)} | "
                f"{len(r.expected_failure_injections)} | {len(r.ci_environment_limitations)} | {len(r.warnings_and_gaps)} |"
            )
        lines.append("")

    for section, title in (
        ("unexpected_errors", "Unexpected Runtime Errors (Fail CI)"),
        ("upstream_issues", "Known Upstream Issues"),
        ("warnings_and_gaps", "Diagnostic Warnings & Verification Gaps"),
    ):
        grouped: list[tuple[str, ClassifiedFinding]] = []
        for r in items:
            for item in getattr(r, section):
                grouped.append((r.target, item))
        if not grouped:
            continue
        lines.append(f"### {title}")
        lines.append("")
        for target, f in grouped[:25]:
            lines.append(f"- `{target}` (`{f.rule}` in `{f.source}:{f.line_no}`, scenario `{f.scenario}`): `{f.message[:180]}`")
        if len(grouped) > 25:
            lines.append(f"- ... and {len(grouped) - 25} more occurrences")
        lines.append("")

    for r in items:
        if r.crash_files or r.junit_failures:
            lines.append(f"### Crash / Test Integrity Failures (`{r.target}`)")
            for c in r.crash_files:
                lines.append(f"- Crash report: `{c}`")
            for j in r.junit_failures:
                lines.append(f"- Test failure: {j}")
            lines.append("")

    return "\n".join(lines)


def _write_summary(md: str, explicit_file: Path | None) -> None:
    target = explicit_file or (Path(os.environ["GITHUB_STEP_SUMMARY"]) if os.environ.get("GITHUB_STEP_SUMMARY") else None)
    if target is not None:
        with target.open("a", encoding="utf-8") as fh:
            fh.write(md + "\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Audit Battle Music CI logs for unexpected runtime errors")
    sub = parser.add_subparsers(dest="command", required=True)

    for cmd_name in ("client", "installed", "file"):
        p = sub.add_parser(cmd_name)
        p.add_argument("--target", required=True)
        p.add_argument("--path", type=Path, required=True)
        if cmd_name == "client":
            p.add_argument("--runner-log", type=Path)
        if cmd_name == "file":
            p.add_argument("--kind", choices=("client", "installed", "build"), default="client")
        p.add_argument("--json-out", type=Path)
        p.add_argument("--summary-file", type=Path)
        p.add_argument("--fail-on-unexpected", action="store_true")
        p.add_argument("--fail-on-critical-only", action="store_true")

    agg = sub.add_parser("summarize")
    agg.add_argument("json_files", nargs="*", type=Path)
    agg.add_argument("--glob-root", type=Path)
    agg.add_argument("--summary-file", type=Path)
    agg.add_argument("--fail-on-unexpected", action="store_true")

    args = parser.parse_args(argv)
    if args.command == "summarize":
        paths = list(args.json_files)
        if args.glob_root is not None and args.glob_root.exists():
            paths.extend(sorted(args.glob_root.rglob("log-audit*.json")))
        reports = []
        for path in paths:
            raw = json.loads(path.read_text(encoding="utf-8"))
            r = AuditReport(target=raw["target"], kind=raw["kind"])
            for field_name in (
                "unexpected_errors",
                "upstream_issues",
                "expected_failure_injections",
                "ci_environment_limitations",
                "warnings_and_gaps",
            ):
                setattr(r, field_name, [ClassifiedFinding(**d) for d in raw.get(field_name, [])])
            r.crash_files = raw.get("crash_files", [])
            r.junit_failures = raw.get("junit_failures", [])
            reports.append(r)
        md = render_markdown_summary(reports, compact_clean=True)
        print(md)
        _write_summary(md, args.summary_file)
        if args.fail_on_unexpected and any(not r.ok for r in reports):
            return 1
        return 0

    if args.command == "client":
        report = audit_client_dir(args.target, args.path, runner_log=args.runner_log)
    elif args.command == "installed":
        report = audit_installed_dir(args.target, args.path)
    else:
        report = audit_log_file(args.target, args.kind, args.path)

    if args.json_out is not None:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(asdict(report), indent=2), encoding="utf-8")

    md = render_markdown_summary([report])
    print(md)
    _write_summary(md, args.summary_file)

    if args.fail_on_unexpected and not report.ok:
        return 1
    if args.fail_on_critical_only and _has_critical_failure(report):
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
