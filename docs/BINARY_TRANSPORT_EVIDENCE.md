# Binary transport into this repository: executed evidence

Status: **RESOLVED at the Git/GitHub layer; connector/native-environment constraint remains.**
Date of original proof: 2026-09-10. Claude branch: `claude/recovery-review-9sp7op`.

## What the Claude recovery review proved

A real binary (`gradle/wrapper/gradle-wrapper.jar`, 43,764 bytes) was committed with an ordinary `git` client, pushed to GitHub, fetched back in a separate fresh clone, and verified by byte length, SHA-256, `git hash-object`, and an independently computed Git object SHA-1. All values matched.

Therefore Git and GitHub are not the source of the previous truncation problem. The failed Base64/text-bridge attempts were limitations of the tool-mediated UTF-8/blob transfer path used by the primary autonomous agent, not a repository limitation.

## Primary-agent correction

The previous project premise that canonical media could not be losslessly persisted in GitHub was too broad. The correct rule is:

- ordinary Git blobs are the target architecture for canonical PNG assets;
- Git LFS is unnecessary at the current asset sizes;
- Base64/text bridges are abandoned and must not be retried;
- post-persistence verification remains mandatory.

Known forbidden evidence remains:

- `5217dea9c0ca85c00d333ffb4241407df68572a6` — wrong/truncated historical candidate;
- `2e40bbfaf4ce78fe8049bf8a1fad0b2472508dab` — truncated text-bridge candidate.

## Source availability correction

The primary ChatGPT environment independently confirmed that the immutable source archive **is available** in the user's ChatGPT Library at:

`/INSTA/insta-canonical-highres-png.zip`

Library size: **25,398,748 bytes**.

The archive was materialized and all 12 Home/Saved derivatives were regenerated locally from the locked crop contracts. Every regenerated PNG matched the existing contract SHA-256. Therefore the remaining problem is not possession of the source bytes in ChatGPT; it is moving those exact bytes into a normal-git-capable environment or otherwise persisting them as ordinary Git blobs without connector truncation.

Canonical `home_workspace.png` remains:

- byte length: `81654`
- SHA-256: `5316c9d9997e5f4dcb061d6494818447e924b2959a41bad23dfe0029cb8011d9`
- Git blob SHA-1: `3b3cec4202a6983c6d48a4f1ba07cc3895783a51`

The other 11 derivatives remain locked in `design/reference/measurement/media-binary-integrity.json`.

## Required persistence procedure

For each canonical PNG:

1. regenerate only from the immutable archive using the checked-in extraction contract;
2. verify local byte length and SHA-256;
3. independently compute Git blob SHA-1 as `SHA1("blob <len>\0" + bytes)`;
4. persist using ordinary Git/native binary transport when available;
5. fetch/clone the persisted repository bytes again;
6. verify byte length + SHA-256 + Git blob SHA-1 after persistence;
7. only then allow `CanonicalMediaFrame` to load the resource.

A successful API response alone is never sufficient evidence.

## Visual-evidence boundary

Persisting canonical media is necessary but not sufficient for visual approval. A screen still requires a real executable `REFERENCE -> ACTUAL -> DIFF` cycle, UI-tree/geometry evidence, and repository thresholds before it can be marked `visual-approved`.
