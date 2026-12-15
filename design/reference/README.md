# Canonical high-resolution references

The visual source of truth is the **first accepted high-resolution design family**.

Canonical binary archive: `/INSTA/insta-canonical-highres-png.zip` in the user's ChatGPT Library.

`canonical-reference-manifest.json` records the exact file name, dimensions, byte size and SHA-256 of every approved reference recovered from that archive. These hashes are an integrity gate: implementation screenshots are never allowed to replace or silently update the canonical reference set.

Ordinary Git/GitHub binary transport was independently proven by Claude recovery PR #9. The protected P0 runner set is now persisted in ordinary Git: five derived 768x1480 canonical references under `design/reference/derived/` and 21 exact media slices under `app/src/main/res/drawable-nodpi/` and `app/src/harness/res/drawable-nodpi/` after PR #11 and PR #16. The immutable 17-file high-resolution source archive remains in ChatGPT Library and is not duplicated wholesale in Git. Base64/text connector bridges remain forbidden, and implementation captures must never be recorded or promoted as replacement goldens.

Persisted binaries are not visual proof. Exact media must pass byte length + SHA-256 + independently computed Git blob SHA-1 verification, and a screen can be marked visually complete only after the executable gate approves a real ACTUAL against its canonical REFERENCE with non-empty runtime Compose UI-tree geometry and DIFF/metrics.
