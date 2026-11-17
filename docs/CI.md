# Pull-request tests and release approval boundaries

## Workflow split

- **PR tests** (`.github/workflows/pr-tests.yml`) runs on `pull_request`, testing GitHub's PR merge commit. To keep routine CI costs down, it uses **one GitHub-hosted Ubuntu 24.04 job** for the Python workflow/release guard tests and Gradle compilation/JVM tests. Xvfb provides a display for desktop UI tests. PRs do not run a macOS or Windows matrix.
- The Gradle command is `build :shared:jvmTest --rerun`. `build` compiles/checks the projects, while the explicit task-scoped rerun ensures Kotlin Multiplatform's shared common/JVM tests actually execute rather than relying on a cached result. Root `test` alone would not select the shared KMP test suite.
- PR validation does **not** build installers, import signing identities, notarize anything, create tags or publish releases. Live-device tests remain opt-in and are disabled in CI.
- **Desktop release** remains separate and retains its macOS Apple Silicon, macOS Intel, Windows x64 and Linux x64 builds for native-platform verification and packaging. Version-tag pushes build, verify and publish those downloads. Its manual dispatch is build-only and cannot publish. Ordinary branch pushes and PR events do not trigger release publication. See [RELEASING.md](RELEASING.md).

The PR job has only `contents: read`, does not reference repository secrets, and checks out code with `persist-credentials: false`. Actions are pinned to full commit SHAs, Gradle cache writes are disabled, and only test reports are uploaded. The runner is a fresh GitHub-hosted machine, never a self-hosted machine holding signing credentials. New commits cancel obsolete runs for the same PR.

## Approval status: public activation is pending

**LogNekko is intentionally still private. The public-fork approval setting is pending, not enabled by this YAML.** Its existing private-fork policy has workflow execution from fork pull requests disabled; this setup does not enable private forks or change token/secret-sharing settings. Same-repository team PRs can run tests normally.

GitHub rejects the public contributor-approval API while a repository is private with `Fork PR approval is not allowed for private repositories.` Before accepting outside contributions after making LogNekko public, enable **Require approval for all external contributors**. Do not assume GitHub's default first-time-contributor policy provides the same protection.

This approval applies to outside contributors under GitHub's membership/permission rules. Repository owners, trusted collaborators and organization members are not all forced through this outside-contributor gate. Requiring approval for every internal PR would be a different setup.

### Activation checklist after the visibility change

1. Change **only LogNekko's** visibility when its owner explicitly requests it. Keep credential/signing repositories private and do not copy their contents into this repository.
2. Open **Settings → Actions → General → Approval for running fork pull request workflows from contributors**.
3. Select **Require approval for all external contributors** and save.
4. Read the setting back and check that it reports `all_external_contributors`.
5. Use an actual outside-contributor fork PR to confirm its test run waits for a maintainer's **Approve workflows to run** action. Review the proposed changes, especially workflow and build-script changes, before approving execution. PR review/merge approval is a separate action.

An administrator can set and verify the policy with:

```sh
gh api --method PUT \
  repos/Commit451/LogNekko/actions/permissions/fork-pr-contributor-approval \
  -f approval_policy=all_external_contributors

gh api \
  repos/Commit451/LogNekko/actions/permissions/fork-pr-contributor-approval \
  --jq .approval_policy
```

These commands do not change repository visibility. Organization/enterprise policies may further restrict the setting; do not weaken those policies to make this repository's workflow run.

## Security boundary

Use the ordinary `pull_request` event for tests. Do not switch to `pull_request_target` and then check out/run contributor code to work around the approval setting. Approving an outside-contributor run does not require exposing Apple signing or notarization credentials to it; those credentials remain confined to the release workflow.

The repository's native approval policy, not a contributor-editable YAML condition or a persistent PR label, must enforce the outside-contributor gate. Until the public activation checklist is completed and verified, do not describe approval gating for public forks as configured.

## Local checks

From the project root:

```sh
python3 -m unittest discover -s scripts -p 'test_release*.py' -v
actionlint .github/workflows/pr-tests.yml .github/workflows/release.yml
./gradlew build :shared:jvmTest --rerun
```

On headless Linux, prefix the Gradle command with `xvfb-run -a`. Reports are under `shared/build/test-results/jvmTest/` and `shared/build/reports/tests/jvmTest/`. In GitHub Actions, download the `pr-tests-ubuntu` report artifact to inspect the actual executed test suites and intentional live-device skips. Platform-specific macOS/Windows behavior is verified by release builds rather than on every PR.
