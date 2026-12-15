# Visual Parity Toolchain Research

**Goal:** maximize visual equivalence between the accepted Inspira screenshots and the real Android application, while keeping code maintainable and testable.

## Recommended stack

### 1. Jetpack Compose with custom design-system primitives — production UI
Use Compose for the real app, but treat Material 3 as Android infrastructure rather than the design authority. The accepted screenshots use a distinctive compact card/grid language; stock navigation/chip/button geometry should not be accepted when it changes the reference.

Reference examples:
- `android/compose-samples` — especially Jetsnack for a custom Compose design system and custom layouts.
- `android/nowinandroid` — production Compose architecture and screenshot testing patterns.

### 2. Roborazzi — primary visual parity engine
Repository: `takahirom/roborazzi`

Why it fits this project:
- Compose screenshot capture;
- reference/actual/compare output;
- verification tasks that fail on image differences;
- configurable comparison threshold and antialias shift handling;
- Compose Preview integration;
- UI-tree JSON sidecar useful to Codex/AI reviewers;
- GitHub Actions examples for posting screenshot diffs.

Decision: **adopt as the primary screenshot/diff library for reference parity.**

Important caveat: cross-source references (AI/Figma raster vs Android-rendered text) can expose font rasterization differences. Use local deterministic fonts, fixed rendering environment, small antialias tolerance and a separate geometry/edge comparison. Do not loosen the global threshold enough to hide layout drift.

### 3. Android Compose Preview Screenshot Testing — secondary regression layer
Official Android tooling can run host-side screenshot tests from Compose previews and generate HTML diff reports.

Decision: use after a screen has matched the external canonical screenshot. It protects the accepted Compose implementation from later regressions. It does **not** replace the original screenshot as product source of truth.

### 4. Maestro — end-to-end visual/interaction verification
Repository/docs: `mobile-dev-inc/maestro` / Maestro documentation.

Relevant capability: `assertScreenshot` compares a running app state with a known image and supports a similarity threshold.

Decision: use for flows that Roborazzi alone cannot prove: real navigation, bottom sheets, dialogs, back behavior, import flow and whole-screen states on a locked emulator.

### 5. OpenCV + Pillow + ImageMagick — metrology and deterministic diff preprocessing
Use local scripts for:
- phone-frame removal;
- app viewport extraction;
- masking dynamic Android status/navigation UI;
- perspective/scale alignment only when needed;
- dominant color extraction;
- edge-map comparison;
- SSIM / changed-pixel metrics;
- heatmap and alpha-overlay generation;
- connected-diff-region detection.

Decision: required. This prevents an AI reviewer or a single screenshot library threshold from becoming the only quality judge.

### 6. Paparazzi — optional fast component renderer
Repository: `cashapp/paparazzi`

Strength: render Android Views/Compose without a physical device/emulator.

Decision: optional fallback/component test tool. Do not run Paparazzi and Roborazzi everywhere by default; duplicate screenshot stacks increase maintenance. Start with Roborazzi because its current comparison/UI-tree/AI-agent-oriented workflow is better aligned with this project.

### 7. Shot / Dropshots — researched, not primary
Repositories:
- `pedrovgs/Shot`
- `dropbox/dropshots`

Both support Android screenshot testing. Shot supports Compose and tolerance; Dropshots performs on-device screenshot assertions.

Decision: do not add initially. Roborazzi + Maestro cover the required levels with less duplication. Keep these as fallback choices if device-specific rendering limitations appear.

## Screenshot-to-code research

### `abi/screenshot-to-code`
Large open-source screenshot/mockup-to-code project. It supports multiple models, iterative refinement, extraction of real visual assets and self-preview of generated code. Its direct stacks are web-oriented (HTML/Tailwind/React/Vue/Ionic/SVG), not native Jetpack Compose.

Decision: use the **methodology**, not its generated web code, for:
- screenshot decomposition;
- asset identification;
- generating multiple candidate interpretations;
- render -> inspect -> refine loops.

### `zwq-top/ui-image-to-code-studio`
Codex-oriented screenshot/authorized-site reconstruction workflow emphasizing visual evidence, browser parity, editable layers and minimal source patches.

Decision: useful methodological reference for Codex agent instructions: preserve evidence, iterate visually, make small patches, keep rollback/revision trace. Do not import its web architecture into Android.

### `cinkhangin/composer`
Figma-like visual designer for Compose Multiplatform with Kotlin source round-trip. Active but not stable.

Decision: experimental only. Potentially useful later for manual visual adjustment of Compose components, but not a production dependency or project blocker.

## Icons
Potential libraries:
- `composablehorizons/composeicons` — Material Symbols, Lucide, Tabler, Heroicons, etc.
- `thelacspace/lucide-compose`

Rule: an icon library is a search catalog, not authority. If no vector matches the reference closely enough, use a project-local vector drawable traced/selected specifically for the reference.

## What NOT to do
- Do not tell Codex “use Material 3 and make it close”.
- Do not accept visual review only by eye.
- Do not auto-approve a regenerated golden.
- Do not make every component responsive/adaptive before the baseline phone reference is matched.
- Do not use dynamic color in canonical visual tests.
- Do not use live network media in screenshot tests.
- Do not compare the decorative outer phone bezel with app screenshots.
- Do not use lossy WebP as the acceptance golden.

## Proposed agent loop
1. **Reference analyst**: extracts geometry/tokens from canonical screenshot.
2. **Codex implementer**: implements one screen/component at a time.
3. **Deterministic visual gate**: Roborazzi + OpenCV metrics.
4. **Independent visual reviewer**: GPT/Claude reviews reference/actual/diff and identifies likely cause of remaining mismatch.
5. **Codex patch pass**: smallest targeted fix.
6. Repeat until gate passes.

No agent may approve its own screen without the deterministic gate.

## Cost policy
- Primary implementation/planning/review models may be paid ChatGPT/Codex and Claude as established for the project.
- Objective image comparison, OpenCV/Pillow/ImageMagick, Roborazzi and Android tooling are local/open-source and should remain free.
- Maestro OSS/local usage is preferred for flow checks; paid cloud functionality is optional, not required.
- Gemini or other models may be used as optional secondary reviewers where free access is available, but are not a required dependency.

## Final recommendation
Adopt this minimum mandatory stack first:

**Compose custom design system + Roborazzi + OpenCV/Pillow visual-diff scripts + Maestro + GitHub Actions artifacts.**

Add official Compose Preview Screenshot Testing as an additional regression layer when the project toolchain supports it cleanly. Keep Paparazzi/Shot/Dropshots/visual Compose editors as alternatives rather than installing all of them.
