# INSTA Mission Control — Design and Operations Contract

## Goal
Provide a user-visible, evidence-first view of INSTA development so project progress does not depend on assistant narration.

## Selected components

### AgentHUD (MIT)
Used as the local live session sensor for Claude Code, OpenAI Codex, Kiro and opencode. `agenthud follow --json` is consumed as a machine-readable event stream; the normal TUI is also opened for direct local viewing.

### INSTA Mission Control Web
A small project-specific dashboard implemented in this repository. It polls the private GitHub repository through the user's existing `gh` authentication and renders active branch, recent commits, draft PRs, issues, CI, autonomous status and agent evidence. No GitHub credential is exposed to the browser.

### Cloudflare Quick Tunnel
Optional temporary HTTPS exposure of the local dashboard for phone/browser observation. The dashboard itself requires a random access token. This is temporary observation infrastructure, not a production service.

## Why not embed a full third-party orchestration platform
`CybermanTX/mission-control` is a strong MIT-licensed reference with agent/task/activity dashboards, GitHub issue sync, agent heartbeats, WebSocket/SSE and direct CLI integration. It is intentionally not copied wholesale into INSTA because its 32-panel/SQLite orchestration surface would add a second product-sized subsystem to an Android app repository. We use its observability patterns while keeping the INSTA dashboard narrow and auditable.

## Evidence hierarchy
1. Git commit / branch / PR SHA.
2. GitHub Actions run and job evidence.
3. Roborazzi/reference/actual/diff artifacts.
4. AgentHUD local session events.
5. `docs/AUTONOMOUS_STATUS.md` ledger.
6. Assistant prose is informational only and cannot override evidence above.

## Stall rules
- MOVING: latest implementation commit <= 10 minutes.
- ACTIVE: >10 and <=30 minutes.
- STALLED: >30 minutes without new repository evidence while implementation is expected.
- INFRA BLOCKED: a failed workflow did not acquire a runner / execute steps.

## Security
- GitHub auth is read from `GITHUB_TOKEN` or `gh auth token` only on the local machine.
- Browser gets no GitHub token.
- Remote observation requires a random dashboard access token.
- No secrets are committed.
