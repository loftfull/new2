# Domain checks — running product logic without the Android SDK

`app/src/main/java/com/inspira/app/domain` and `.../data` contain no Android
imports. All seven files are plain Kotlin, so the Kotlin compiler alone can
build and execute them — no AGP, no `android.jar`, no emulator.

That matters because this repository has never compiled. Hosted Actions has
executed zero repository steps (485 runs on `visual-qa-tools.yml`, 0 successes),
and the Android toolchain is unreachable from any CI we have: AGP resolves
through `maven.google.com` -> `dl.google.com`, which is refused.

This harness closes the smallest useful part of that gap. It cannot check a
single Composable, and it is **not** another visual gate — it runs the product's
own search, filter and sort logic and asserts on the answers.

## Run

    tools/domain_check/run.sh        # Linux / macOS
    tools\domain_check\run.cmd       # Windows

First run downloads the pinned Kotlin 2.3.21 compiler from Maven Central into
`tools/domain_check/.cache` (~62 MB, git-ignored). Exit code is non-zero when a
check fails.

## Scope

- IN: `domain/*.kt`, `data/*.kt` — models, search, filters, sort, indexes.
- OUT: anything under `ui/` (Compose), anything touching `R.drawable`,
  Robolectric captures, the visual gate.

Keep it that way. If a check here starts needing an Android type, it belongs in
`app/src/test` behind Gradle instead.
