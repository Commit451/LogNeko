"""Regression guards for the PR/release workflow boundary; no GitHub writes."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]


class PullRequestWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.workflow = (ROOT / ".github/workflows/pr-tests.yml").read_text()
        self.release = (ROOT / ".github/workflows/release.yml").read_text()

    def test_build_and_release_use_the_gradle_daemon_jdk(self):
        daemon = (ROOT / "gradle/gradle-daemon-jvm.properties").read_text()
        self.assertIn("toolchainVersion=21", daemon.splitlines())
        for workflow in (self.workflow, self.release):
            self.assertEqual(re.findall(r"java-version: '(\d+)'", workflow), ["21"])

    def test_pr_trigger_is_unprivileged_and_not_a_release_trigger(self):
        header = self.workflow.split("jobs:", 1)[0]
        self.assertIn("on:\n  pull_request:\n", header)
        for event in ("pull_request_target:", "workflow_run:", "workflow_dispatch:", "  push:"):
            self.assertNotIn(event, header)
        self.assertIn("permissions:\n  contents: read\n", header)
        self.assertNotRegex(self.workflow, r"(?m)^\s*[\w-]+:\s*write\s*$")
        self.assertIn("cancel-in-progress: true", header)
        self.assertIn("github.event.pull_request.number", header)

    def test_only_one_ubuntu_hosted_job_is_used(self):
        runners = re.findall(r"(?m)^\s+runs-on:\s*([^\s]+)\s*$", self.workflow)
        self.assertEqual(runners, ["ubuntu-24.04"])
        jobs = re.findall(r"(?m)^  ([\w-]+):\s*$", self.workflow.split("jobs:", 1)[1])
        self.assertEqual(jobs, ["test"])
        self.assertNotIn("matrix", self.workflow)
        self.assertNotIn("self-hosted", self.workflow)
        actions = re.findall(r"uses:\s*([^\s#]+)", self.workflow)
        self.assertTrue(actions)
        for action in actions:
            self.assertRegex(action, r"^[\w./-]+@[0-9a-f]{40}$")

    def test_pr_code_has_no_signing_credentials_or_publication_steps(self):
        for forbidden in ("secrets.", "secrets:", "GH_TOKEN:", "GITHUB_TOKEN:",
                          "macos_release.py", "publish_release.py", "gh release",
                          "createDistributable", "packageDistribution", "notarize"):
            self.assertNotIn(forbidden, self.workflow)
        self.assertIn("persist-credentials: false", self.workflow)
        self.assertIn("cache-read-only: true", self.workflow)
        self.assertIn("LOGNEKO_REQUIRE_SIGNING: 'false'", self.workflow)
        for name in ("LOGNEKO_SIGNING_IDENTITY", "LOGNEKO_SIGNING_KEYCHAIN",
                     "LOGCAT_TEST_ADB", "LOGCAT_TEST_SERIAL", "LOGCAT_TEST_FIXTURE_APK"):
            self.assertIn(f"{name}: ''", self.workflow)

    def test_kmp_tests_are_explicitly_executed_on_ubuntu(self):
        commands = [line.strip() for line in self.workflow.splitlines() if line.strip().startswith("run:") and "gradlew" in line]
        self.assertEqual(len(commands), 1)
        for command in commands:
            self.assertIn("build :shared:jvmTest --rerun", command)
            self.assertIn("--no-daemon --max-workers=2", command)
        self.assertTrue(any("xvfb-run -a ./gradlew" in command for command in commands))
        self.assertNotIn("gradlew.bat", self.workflow)
        self.assertIn("python -m unittest discover -s scripts -p 'test_release*.py' -v", self.workflow)
        self.assertIn("if: always()", self.workflow)
        self.assertIn("shared/build/test-results/", self.workflow)
        self.assertIn("name: pr-tests-ubuntu", self.workflow)
        self.assertNotIn("binaries/", self.workflow)

    def test_release_publication_stays_tag_only(self):
        header = self.release.split("jobs:", 1)[0]
        self.assertNotIn("pull_request", header)
        self.assertIn("    tags:\n", header)
        self.assertIn("- 'v*'", header)
        self.assertIn("- '[0-9]*'", header)
        self.assertIn("if: github.event_name == 'push' && startsWith(github.ref, 'refs/tags/')", self.release)
        documentation = (ROOT / "docs/CI.md").read_text()
        self.assertIn("all_external_contributors", documentation)
        self.assertIn("pending", documentation)


if __name__ == "__main__":
    unittest.main()
