> Исторический документ. Для текущей версии используйте [передачу Recovery 0.79.4](RECOVERY_HANDOFF.md).

# Recovery 0.70.0 · 14 декабря 2026

Актуальные исходники для анализа в [loftfull/INSTA](https://github.com/loftfull/INSTA/tree/recovery/knowledge-hub-0.70.0), ветка `recovery/knowledge-hub-0.70.0`. Проверка в `app/build.gradle.kts` должна показывать `versionCode = 71`, `versionName = "0.70.0-recovery"`. Предыдущая база – `c761e56`. [Изменения, ограничения и сценарии проверки](RECOVERY_AUDIT_070.md).

---

## Архив прежних версий

# Knowledge Hub AI — GitHub handoff

This repository contains the current Android recovery build and its complete
source tree for inspection by additional AI models and maintainers.

## Canonical source

- Primary repository: `loftfull/INSTA` (private, active)
- Primary branch: `main`
- Primary branch URL: `https://github.com/loftfull/INSTA/tree/main`
- Integrated recovery branch: `recovery/knowledge-hub-main`
- Primary release tag: `v0.24.0-insta-main`
- Previous handoff mirror: `loftfull/saved-library/recovery/knowledge-hub-0.24-handoff`
- Local integration branch: `recovery/knowledge-hub-2026-12-10`
- Source baseline before this handoff: `416fce3f6415cf8e370f3f344acc47e5fa6a54f0`
- Application id: `com.inspira.app.recovery`
- Version: `0.24.0-recovery` (version code `25`)
- Stack: Kotlin, Jetpack Compose, Gradle wrapper, local-first recovery store

The recovery implementation is now the canonical direction on
`loftfull/INSTA/main`. The old `saved-library` branch remains as a private
rollback mirror; new work must target `INSTA/main` and must not fork the
mirror again.

## Verified build

The following checks passed for the source baseline in the controlled build
environment (with the private recovery keystore supplied outside the
repository):

```text
./gradlew assembleRelease
./gradlew lintRelease
./gradlew test --tests 'com.inspira.app.recovery.LibraryRecoveryTest'
./gradlew test --tests 'com.inspira.app.recovery.RecoveryLargeFontTest'
./gradlew connectedDebugAndroidTest --tests '*RecoveryRuntimeTest'
```

Recovery test result: 33 tests, 0 failures, 0 errors, 0 skipped.

## Delivery artifact

The handoff includes the signed APK and its evidence under
`artifacts/knowledge-hub-recovery-0.24.0/`:

- `Knowledge-Hub-Recovery-0.24.0.apk`
- `SHA256SUMS.txt`
- `apksigner-verify.txt`
- `DOWNLOAD.md`
- `screenshots/`
- XML test reports

APK SHA-256:

```text
513c23971bcc165a1e9f8dce34210493396e8189ac3842e60c1287113af2cb1b
```

Signing certificate SHA-256:

```text
cebd6b332f1b14eb0608a2a2c3dc38da89369fc29098d2fbbb6683a18ed88ada
```

## Data and privacy boundary

The app's two delivery archives remain in
`app/src/main/assets/delivery/` as historical copies. They contain imported
user material and belong in this private repository. Since 0.42, ordinary
debug and release builds exclude this source directory, and Recovery tests
use synthetic data. A local recovery build can include copied archives only
through the explicit external directory described in [README](../README.md).
The signing key, `local.properties`,
credentials, API keys and tokens are not present in the repository.

Keep the historical archives and repository private. Standard builds start with
an empty library. Use the package composition check before distributing any APK.

## Reproducibility

From a checkout of the primary `main` branch (or
`v0.24.0-insta-main`), source inspection and tests are
reproducible. A signed release rebuild additionally requires the private
keystore; it is intentionally not stored in GitHub:

```bash
# Supply these values only through a local secret manager or shell session.
export RECOVERY_KEYSTORE=/secure/path/recovery.jks
export RECOVERY_STORE_PASSWORD=...
export RECOVERY_KEY_PASSWORD=...
./gradlew :app:assembleRelease -PrecoveryArmOnly=true
python -m tools.verify_recovery_apk app/build/outputs/apk/release/app-release.apk
sha256sum app/build/outputs/apk/release/app-release.apk
```

The exact signed APK and its checksum are already included in the handoff, so
no signing key is needed to install or verify the delivered build.

Because the repository is private, the unauthenticated GitHub `raw/main` URL
returns 404 by design. Download the APK from the file page using **Download
raw**, or use the authenticated Contents API command in
`artifacts/knowledge-hub-recovery-0.24.0/DOWNLOAD.md`.

The current source documents are `PROJECT_STATUS.md`, `ARCHITECTURE.md`,
`DESIGN.md`, `SCREEN_MANIFEST.md`, `TEST_REPORT.md` and `DECISIONS.md`.
