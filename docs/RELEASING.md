# Tagged desktop releases

The **Desktop release** workflow in `.github/workflows/release.yml` builds native distributions when a tag matching **`MAJOR.MINOR.PATCH`** or **`vMAJOR.MINOR.PATCH`** is pushed. The exact pushed tag spelling is preserved in the GitHub Release.

Pull requests are checked by a separate, secret-free **PR tests** workflow; they do not run this release workflow. The public-fork approval policy is a GitHub repository setting and remains pending while the repository is private. See [PR tests and approval setup](CI.md).

## Publish a version

From a tested, up-to-date `main` checkout:

```sh
git switch main
git pull --ff-only
git tag <new-version>
git push origin <new-version>
```

Use a new version for each release, and do not publish both spellings of the same version. Both lightweight and annotated tags are supported. Tags starting with a digit or `v` trigger validation; malformed version tags fail before building, and unrelated tags are ignored. Prerelease suffixes, build metadata, and leading zeroes are intentionally not supported by this first native-installer pipeline. Versions must fit the Windows MSI limits: `255.255.65535`.

The workflow checks out the exact tagged commit, runs the tests, packages each operating system on its native runner, verifies the advertised architecture and version, and launches the bundled app. Linux uses Xvfb for desktop tests. The live-ADB integration test is deliberately disabled on hosted runners so a release does not depend on, or clear, an attached device.

All platform builds must pass before publishing. The final job creates a **draft** release, uploads the complete download set, reads every asset back to verify its size and GitHub SHA-256 digest, and only then publishes. Existing published assets are never overwritten; a moved tag or conflicting draft is rejected. No PAT is required: only the final job receives `contents: write` through the repository's built-in `GITHUB_TOKEN`. The macOS jobs additionally require the signing/notarization secrets documented below and refuse unsigned fallback releases.

## Downloads

Every release includes Java, the application, and its dependencies:

- **macOS Apple Silicon:** `LogNeko-<version>-macos-arm64.dmg`
- **macOS Intel:** `LogNeko-<version>-macos-x64.dmg`
- **Windows x64:** `LogNeko-<version>-windows-x64.msi` and a portable `.zip`
- **Linux x64:** `LogNeko-<version>-linux-x64.deb` and a portable `.tar.gz`
- **SHA256SUMS** and **INSTALL.md**

Users still need their own Android SDK Platform-Tools (`adb`) and an authorized device/emulator. The Windows MSI is a per-user install with a stable upgrade UUID; Linux DEB metadata uses the lowercase package name `logneko`. Portable archives must be extracted in full: do not move the native launcher away from its bundled runtime and libraries.

The workflow uses explicit standard hosted runners: `macos-15`, `macos-15-intel`, `windows-2025`, and `ubuntu-24.04`. Action dependencies are pinned to full commit SHAs. Installer builds are unminified Compose distributions, retaining the same runtime behavior as the locally verified app.

## Build without publishing

Use **Actions → Desktop release → Run workflow**, or:

```sh
gh workflow run release.yml --ref main -f version=0.1.0
```

Manual runs build and verify all platforms but **cannot publish a release or create a tag**. Download the `dist-*` artifacts and the `release-metadata-<version>` artifact from the completed workflow run. These intermediate Actions artifacts have limited retention; published GitHub Release assets do not depend on that retention.

## Version handling

The application bundle ID and Kotlin package are **`com.commit451.logneko`**; the desktop entry point is `com.commit451.logneko.MainKt`. Release verification checks both the actual macOS bundle identifier and packaged launcher configuration. The displayed app name is **LogNeko**.

The single-k identity is first published in **0.0.5** (`0.0.4` was an unpublished candidate); earlier published downloads keep their original identities and filenames. macOS treats the renamed bundle as a different app, so an older installed copy may remain alongside `LogNeko.app`. The Linux package is now `logneko`; remove an older package separately if needed. The Windows upgrade UUID remains unchanged.

The existing Java Preferences storage path `com/commit451/logcat` is deliberately retained for ADB and display settings. Starting in **0.0.8**, active filters and named presets use AndroidX Preferences DataStore; legacy filters are imported once and their old copy remains read-only for downgrade safety. See [filter storage](FILTERS.md#storage-and-restoration) for file locations. The retired My packages preference is no longer read; old `package:mine` queries remain editable with an explicit-package error. That compatibility storage path is not the bundle ID. The existing Commit 451 Developer ID certificate and Apple notarization credentials are reused; a product rename does not require new certificates or account-holder setup. Each newly built DMG is still signed and notarized independently.

The tag controls the in-app label, `--version` output, native package versions, asset filenames, and checksums. `gradle.properties` supplies the local development default. Override it for a local packaging check with:

```sh
./gradlew -PappVersion=0.2.3 build :desktopApp:createDistributable :desktopApp:packageDistributionForCurrentOS
```

JDK 21's macOS packager rejects zero-major versions. The internal macOS version is therefore always `(major + 1).minor.patch`; for example, `v0.1.0` has internal version `1.1.0` but displays **0.1.0** in Finder and the app. Offsetting every major keeps native versions increasing when moving from 0.x to 1.x. Release asset filenames always use the real tag version.

## Access and signing

**Repository visibility is not changed by this workflow.** A private repository's releases are only downloadable by people who have repository access. Public downloads require a deliberate repository-visibility or separate public-distribution decision.

- Starting with **0.0.3**, released macOS apps are **Developer ID Application signed by Commit 451 LLC and notarized by Apple**. Both Apple Silicon and Intel DMGs carry a stapled notarization ticket.
- Windows packages are **unsigned**.
- macOS may still show its normal first-open confirmation. Users should download the new DMG and replace the older app in Applications rather than bypass Gatekeeper for an old unsigned copy. SmartScreen and managed-computer policies may apply separately. Do not disable operating-system protections globally.
- Local Gradle builds without signing configuration remain ad-hoc development builds, **not notarized releases**. Release staging deliberately rejects them.

### Required GitHub Actions secrets

Configure these for the LogNeko repository, supplying values through secure files/stdin rather than committing credentials:

- `MACOS_CERTIFICATE_P12`: base64-encoded, password-encrypted PKCS#12 containing the **Developer ID Application** certificate, its matching private key, and Apple intermediate certificate.
- `MACOS_CERTIFICATE_PASSWORD`: that PKCS#12 password.
- `APPLE_API_KEY_ID`, `APPLE_API_ISSUER_ID`, `APPLE_API_PRIVATE_KEY`: the authorized App Store Connect team key used by `notarytool`.

The expected signing team is pinned in `scripts/macos_release.py`. Apple Distribution and Apple Development certificates are not interchangeable with Developer ID Application. Creating the latter may require the Apple Developer Account Holder, even when a team API key can authenticate notarization. No iOS certificate needs to be replaced or revoked.

`macos_release.py setup` imports the identity into a temporary build-only keychain, verifies its type/team, and exports the public identity and keychain path through `GITHUB_ENV`. It never changes the default keychain or prints secrets. `cleanup` runs even after failure and removes only this build's keychain and temporary credential files. Persistent backup signing material must be stored securely outside the repository.

### Signing and notarization order

1. Compose/jpackage signs nested native libraries, the Java runtime and app with Developer ID and secure timestamps. The app uses Hardened Runtime with Compose's Java-runtime entitlements. JDK 21 does not sign the outer DMG, so the notarization script explicitly signs that final container too.
2. The version-metadata hook preserves the real marketing version and refreshes the outer app signature using the **same Developer ID**, never ad-hoc signing over a signed build.
3. `macos_release.py notarize --version <version>` submits the **final DMG**, retains its submission ID/digest before waiting, reads Apple's result and validation log back, requires `Accepted` for that exact digest, then staples and validates the ticket.
4. Release staging verifies the expected Developer ID team, timestamps, Hardened Runtime, stapled DMG ticket, and Gatekeeper acceptance of both the DMG and its mounted app. It then checks identity/version/architecture, bundled-runtime startup and GUI launch. Checksums are generated **after** stapling.

Notarization receipts and Apple's validation logs are retained in `build/reports/notarization/` and the platform report artifact; private keys and keychains are not. If Apple is still processing after the bounded wait, the job fails without publishing. A failed macOS job also retains the original DMG and receipt in a `notarization-retry-*` diagnostic artifact, separate from release downloads. Restore those files and rerun the notarization command to resume the same submission without uploading again. A rebuilt/different DMG requires deliberate receipt review; do not reuse a ticket for changed bytes.

## Failure and rerun behavior

- A failed build does not publish a partial release.
- A failed upload/verification leaves an unpublished draft. Rerun the failed jobs while the intermediate artifacts are available.
- Rerunning publication with the same files is idempotent: matching uploaded files are reused, not replaced.
- Rebuilding all packages may change native signing/archive bytes even for the same commit. If this conflicts with an existing draft, inspect/remove that draft manually before retrying. Published releases are never replaced; use a new version tag.
- Do not move or reuse a released tag. The publisher verifies the live tag commit before upload and again before publication.

## Local validation

### macOS installer icon

The mounted DMG's Finder title-bar/volume icon is separate from the contained
application's icon. Both use `desktopApp/icons/logneko.icns`. Compose supplies
`--icon` when creating the app image but omits it when packaging an existing app
image, so the DMG tasks explicitly pass the same icon to jpackage. Without this,
the installer volume falls back to Java's mascot even though the app looks correct.

Release staging checks the mounted `.VolumeIcon.icns` against the source artwork
and requires Finder's custom-icon flag on the volume. This runs for both Mac
architectures, without modifying the signed/notarized installer.

### Commands

```sh
python3 -m unittest discover -s scripts -p 'test_release*.py' -v
actionlint .github/workflows/release.yml
./gradlew build :desktopApp:createDistributable
```

Release-script unit tests use explicitly synthetic fixtures; they do not claim to build native installers or call the live GitHub release API. The real workflow's build/staging steps perform native packaging, archive integrity checks, version/architecture checks, bundled-runtime startup, and GUI smoke checks. On macOS the actual DMG is mounted and its app launched; on Linux the actual DEB is extracted and its app launched. Windows verifies the MSI container and launches the corresponding packaged application image, rather than claiming a full interactive MSI-install test.
