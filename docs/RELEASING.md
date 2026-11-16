# Tagged desktop releases

The **Desktop release** workflow in `.github/workflows/release.yml` builds native distributions when a tag matching **`MAJOR.MINOR.PATCH`** or **`vMAJOR.MINOR.PATCH`** is pushed. The exact pushed tag spelling is preserved in the GitHub Release.

## Publish a version

From a tested, up-to-date `main` checkout:

```sh
git switch main
git pull --ff-only
git tag 0.0.2
git push origin 0.0.2
```

Use a new version for each release, and do not publish both spellings of the same version. Both lightweight and annotated tags are supported. Tags starting with a digit or `v` trigger validation; malformed version tags fail before building, and unrelated tags are ignored. Prerelease suffixes, build metadata, and leading zeroes are intentionally not supported by this first native-installer pipeline. Versions must fit the Windows MSI limits: `255.255.65535`.

The workflow checks out the exact tagged commit, runs the tests, packages each operating system on its native runner, verifies the advertised architecture and version, and launches the bundled app. Linux uses Xvfb for desktop tests. The live-ADB integration test is deliberately disabled on hosted runners so a release does not depend on, or clear, an attached device.

All platform builds must pass before publishing. The final job creates a **draft** release, uploads the complete download set, reads every asset back to verify its size and GitHub SHA-256 digest, and only then publishes. Existing published assets are never overwritten; a moved tag or conflicting draft is rejected. No PAT or signing secrets are required: only the final job receives `contents: write` through the repository's built-in `GITHUB_TOKEN`.

## Downloads

Every release includes Java, the application, and its dependencies:

- **macOS Apple Silicon:** `LogNekko-<version>-macos-arm64.dmg`
- **macOS Intel:** `LogNekko-<version>-macos-x64.dmg`
- **Windows x64:** `LogNekko-<version>-windows-x64.msi` and a portable `.zip`
- **Linux x64:** `LogNekko-<version>-linux-x64.deb` and a portable `.tar.gz`
- **SHA256SUMS** and **INSTALL.md**

Users still need their own Android SDK Platform-Tools (`adb`) and an authorized device/emulator. The Windows MSI is a per-user install with a stable upgrade UUID; Linux DEB metadata uses the lowercase package name `lognekko`. Portable archives must be extracted in full: do not move the native launcher away from its bundled runtime and libraries.

The workflow uses explicit standard hosted runners: `macos-15`, `macos-15-intel`, `windows-2025`, and `ubuntu-24.04`. Action dependencies are pinned to full commit SHAs. Installer builds are unminified Compose distributions, retaining the same runtime behavior as the locally verified app.

## Build without publishing

Use **Actions → Desktop release → Run workflow**, or:

```sh
gh workflow run release.yml --ref main -f version=0.1.0
```

Manual runs build and verify all platforms but **cannot publish a release or create a tag**. Download the `dist-*` artifacts and the `release-metadata-<version>` artifact from the completed workflow run. These intermediate Actions artifacts have limited retention; published GitHub Release assets do not depend on that retention.

## Version handling

The application bundle ID and Kotlin package are **`com.commit451.lognekko`**; the desktop entry point is `com.commit451.lognekko.MainKt`. Release verification checks both the actual macOS bundle identifier and packaged launcher configuration. The displayed app name remains **LogNekko**.

This replaces the earlier `com.commit451.logcat` bundle identity, so macOS treats it as a different app identity. The existing Java Preferences storage path `com/commit451/logcat` is deliberately retained to preserve the saved ADB path, My packages, and saved filters. That compatibility storage path is not the bundle ID. Older published downloads are unchanged; the new identity takes effect in the next release.

The tag controls the in-app label, `--version` output, native package versions, asset filenames, and checksums. `gradle.properties` supplies the local development default. Override it for a local packaging check with:

```sh
./gradlew -PappVersion=0.2.3 build :desktopApp:createDistributable :desktopApp:packageDistributionForCurrentOS
```

JDK 21's macOS packager rejects zero-major versions. The internal macOS version is therefore always `(major + 1).minor.patch`; for example, `v0.1.0` has internal version `1.1.0` but displays **0.1.0** in Finder and the app. Offsetting every major keeps native versions increasing when moving from 0.x to 1.x. Release asset filenames always use the real tag version.

## Access and signing

**Repository visibility is not changed by this workflow.** A private repository's releases are only downloadable by people who have repository access. Public downloads require a deliberate repository-visibility or separate public-distribution decision.

- macOS apps are **ad-hoc signed, not Developer ID signed or notarized**.
- Windows packages are **unsigned**.
- Gatekeeper/SmartScreen may require per-app approval. Verify the source and checksums before approving; do not disable operating-system protections globally. Managed computers may prohibit unsigned applications.
- A future signing setup needs to replace the macOS ad-hoc signing hook, not run an ad-hoc re-sign after Developer ID signing/notarization.

## Failure and rerun behavior

- A failed build does not publish a partial release.
- A failed upload/verification leaves an unpublished draft. Rerun the failed jobs while the intermediate artifacts are available.
- Rerunning publication with the same files is idempotent: matching uploaded files are reused, not replaced.
- Rebuilding all packages may change native signing/archive bytes even for the same commit. If this conflicts with an existing draft, inspect/remove that draft manually before retrying. Published releases are never replaced; use a new version tag.
- Do not move or reuse a released tag. The publisher verifies the live tag commit before upload and again before publication.

## Local validation

```sh
python3 -m unittest discover -s scripts -p 'test_release*.py' -v
actionlint .github/workflows/release.yml
./gradlew build :desktopApp:createDistributable
```

Release-script unit tests use explicitly synthetic fixtures; they do not claim to build native installers or call the live GitHub release API. The real workflow's build/staging steps perform native packaging, archive integrity checks, version/architecture checks, bundled-runtime startup, and GUI smoke checks. On macOS the actual DMG is mounted and its app launched; on Linux the actual DEB is extracted and its app launched. Windows verifies the MSI container and launches the corresponding packaged application image, rather than claiming a full interactive MSI-install test.
