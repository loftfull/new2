# INSTA Mission Control

Evidence-first live dashboard for `loftfull/INSTA`.

It combines two independent streams:

1. **GitHub truth** — active branch, commits, draft PRs, issues/blockers, Actions runs and `docs/AUTONOMOUS_STATUS.md`, refreshed every 10 seconds.
2. **AgentHUD live feed** — local Claude Code / OpenAI Codex / Kiro / opencode session events via `agenthud follow --json`.

The dashboard does not infer success from assistant prose. It shows observable repository/session evidence and marks stale activity as stalled.

## Windows one-click start

From a local clone of `loftfull/INSTA`:

```powershell
powershell -ExecutionPolicy Bypass -File .\mission-control\scripts\Start-INSTA-MissionControl.ps1
```

The script checks/installs Node.js, GitHub CLI, AgentHUD and cloudflared where possible, starts the web dashboard, opens AgentHUD in another terminal, and creates a temporary HTTPS `trycloudflare.com` URL for phone access. The remote URL contains a random access token and is copied to the clipboard.

Use `-NoTunnel` for local-only mode.

## Security

- GitHub private-repo access stays on the local machine via `gh auth token`; the browser never receives the GitHub token.
- The temporary web dashboard requires a random access token/cookie.
- Cloudflare Quick Tunnel is intended for temporary observation, not permanent production hosting.
- No API keys are committed.

## Live states

- `MOVING`: last implementation commit <= 10 min.
- `ACTIVE`: <= 30 min.
- `STALLED`: > 30 min without repository evidence.
- `INFRA BLOCKED`: latest GitHub Actions failure occurred before any runner step started.

## Requirements

Windows PowerShell; Node.js 20+; GitHub CLI authentication for private repo access. AgentHUD supports Codex/Claude and is MIT licensed.
