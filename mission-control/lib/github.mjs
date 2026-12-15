import { execFileSync } from 'node:child_process';
import { classifyRecency, deriveProjectHealth, normalizeRun } from './status.mjs';

function ghToken() {
  if (process.env.GITHUB_TOKEN) return process.env.GITHUB_TOKEN.trim();
  try {
    return execFileSync('gh', ['auth', 'token'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
  } catch {
    return '';
  }
}

export class GitHubClient {
  constructor(repo = process.env.INSTA_REPO || 'loftfull/INSTA') {
    this.repo = repo;
    this.token = ghToken();
  }

  async request(path) {
    const headers = { Accept: 'application/vnd.github+json', 'X-GitHub-Api-Version': '2022-11-28' };
    if (this.token) headers.Authorization = `Bearer ${this.token}`;
    const timeoutMs = Number(process.env.GITHUB_HTTP_TIMEOUT_MS || 8000);
    const response = await fetch(`https://api.github.com${path}`, { headers, signal: AbortSignal.timeout(timeoutMs) });
    if (!response.ok) {
      const text = await response.text();
      throw new Error(`GitHub ${response.status}: ${text.slice(0, 240)}`);
    }
    return response.json();
  }

  async contents(path, ref) {
    const encodedPath = path.split('/').map(encodeURIComponent).join('/');
    const query = ref ? `?ref=${encodeURIComponent(ref)}` : '';
    const data = await this.request(`/repos/${this.repo}/contents/${encodedPath}${query}`);
    if (!data?.content) return '';
    return Buffer.from(data.content, 'base64').toString('utf8');
  }

  async snapshot() {
    const branch = process.env.INSTA_BRANCH || 'codex/phase-1-foundation';
    const [repo, prs, issuesRaw, commits, runs, branchInfo, artifactIndex] = await Promise.all([
      this.request(`/repos/${this.repo}`),
      this.request(`/repos/${this.repo}/pulls?state=open&per_page=20&sort=updated&direction=desc`),
      this.request(`/repos/${this.repo}/issues?state=open&per_page=50&sort=updated&direction=desc`),
      this.request(`/repos/${this.repo}/commits?sha=${encodeURIComponent(branch)}&per_page=20`),
      this.request(`/repos/${this.repo}/actions/runs?branch=${encodeURIComponent(branch)}&per_page=20`),
      this.request(`/repos/${this.repo}/branches/${encodeURIComponent(branch)}`).catch(() => null),
      this.request(`/repos/${this.repo}/actions/artifacts?per_page=100`).catch(() => ({ artifacts: [] })),
    ]);

    const issues = issuesRaw.filter(item => !item.pull_request);
    const latestRunRaw = runs.workflow_runs?.[0] || null;
    let latestRun = null;
    if (latestRunRaw) {
      const jobs = await this.request(`/repos/${this.repo}/actions/runs/${latestRunRaw.id}/jobs?per_page=100`).then(x => x.jobs || []).catch(() => []);
      latestRun = normalizeRun(latestRunRaw, jobs);
    }

    const latestCommit = commits?.[0] || null;
    const recency = classifyRecency(latestCommit?.commit?.committer?.date || latestCommit?.commit?.author?.date);
    const blockers = issues.filter(issue => /block|stuck|infra|failure/i.test(`${issue.title} ${(issue.labels || []).map(x => x.name).join(' ')}`));
    const health = deriveProjectHealth({ recency, latestRun, blockers });

    const [statusDoc, ledgerText] = await Promise.all([
      this.contents('docs/AUTONOMOUS_STATUS.md', branch).catch(() => ''),
      this.contents('ops/project-state.json', branch).catch(() => ''),
    ]);
    let ledger = null;
    if (ledgerText) {
      try { ledger = JSON.parse(ledgerText); } catch {}
    }

    const runById = new Map((runs.workflow_runs || []).map(run => [run.id, run]));
    const visualArtifacts = (artifactIndex.artifacts || [])
      .filter(a => a.workflow_run?.head_branch === branch && /roborazzi|visual|screenshot|actual|diff|ui[-_ ]?tree/i.test(a.name || ''))
      .map(a => {
        const run = runById.get(a.workflow_run?.id);
        return {
          id: a.id, name: a.name, size: a.size_in_bytes || 0, expired: Boolean(a.expired),
          createdAt: a.created_at, updatedAt: a.updated_at,
          runUrl: run?.html_url || (a.workflow_run?.id ? `https://github.com/${this.repo}/actions/runs/${a.workflow_run.id}` : null),
          runName: run?.name || 'workflow artifact',
        };
      });

    const openPr = prs.find(pr => pr.head?.ref === branch) || prs[0] || null;
    const inferredAgents = buildAgentCards({ latestCommit, latestRun, openPr, issues, statusDoc });
    const agents = Array.isArray(ledger?.agents) && ledger.agents.length ? ledger.agents : inferredAgents;
    const stages = Array.isArray(ledger?.stages) ? ledger.stages : [];
    const ledgerUpdatedAt = ledger?.updatedAt || null;
    const ledgerRecency = classifyRecency(ledgerUpdatedAt);
    const latestCommitAt = latestCommit?.commit?.committer?.date || latestCommit?.commit?.author?.date || null;
    const ledgerStaleAgainstCommit = Boolean(ledgerUpdatedAt && latestCommitAt && Date.parse(latestCommitAt) - Date.parse(ledgerUpdatedAt) > 5 * 60_000);
    const visualEvidence = {
      ...(ledger?.visualEvidence || {}),
      artifacts: visualArtifacts,
      latestRunUrl: latestRunRaw?.html_url || null,
      referenceUrl: `https://github.com/${this.repo}/tree/${encodeURIComponent(branch)}/design/reference`,
    };

    return {
      generatedAt: new Date().toISOString(),
      repo: { name: repo.full_name, private: repo.private, url: repo.html_url, defaultBranch: repo.default_branch },
      branch: { name: branch, sha: branchInfo?.commit?.sha || latestCommit?.sha || null },
      health,
      recency,
      latestCommit: latestCommit ? {
        sha: latestCommit.sha,
        shortSha: latestCommit.sha.slice(0, 7),
        message: latestCommit.commit?.message?.split('\n')[0] || '',
        date: latestCommit.commit?.committer?.date || latestCommit.commit?.author?.date,
        url: latestCommit.html_url,
      } : null,
      latestRun,
      pullRequests: prs.slice(0, 8).map(pr => ({
        number: pr.number, title: pr.title, draft: pr.draft, state: pr.state, updatedAt: pr.updated_at,
        url: pr.html_url, head: pr.head?.ref, base: pr.base?.ref, sha: pr.head?.sha,
      })),
      issues: issues.slice(0, 12).map(issue => ({
        number: issue.number, title: issue.title, updatedAt: issue.updated_at, url: issue.html_url,
        labels: (issue.labels || []).map(x => typeof x === 'string' ? x : x.name),
      })),
      commits: commits.slice(0, 10).map(c => ({
        sha: c.sha, shortSha: c.sha.slice(0,7), message: c.commit?.message?.split('\n')[0] || '',
        date: c.commit?.committer?.date || c.commit?.author?.date, url: c.html_url,
      })),
      workflowRuns: (runs.workflow_runs || []).slice(0, 8).map(r => ({
        id: r.id, name: r.name, status: r.status, conclusion: r.conclusion, branch: r.head_branch,
        createdAt: r.created_at, updatedAt: r.updated_at, url: r.html_url,
      })),
      agents,
      stages,
      ledger: ledger ? { updatedAt: ledgerUpdatedAt, recency: ledgerRecency, staleAgainstCommit: ledgerStaleAgainstCommit, phase: ledger.phase, phaseTitle: ledger.phaseTitle, overallState: ledger.overallState } : null,
      visualEvidence,
      autonomousStatus: statusDoc,
    };
  }
}

function buildAgentCards({ latestCommit, latestRun, openPr, issues, statusDoc }) {
  const commitRecency = classifyRecency(latestCommit?.commit?.committer?.date || latestCommit?.commit?.author?.date);
  const watchdogIssue = issues.find(i => /watchdog/i.test(i.title));
  const visualIssue = issues.find(i => /visual|pixel|parity/i.test(i.title));
  return [
    {
      id: 'build', name: 'Build / Codex', role: 'UI + Android implementation',
      state: commitRecency === 'moving' ? 'working' : commitRecency === 'active' ? 'active' : 'waiting',
      detail: openPr ? `PR #${openPr.number}: ${openPr.title}` : 'No active implementation PR detected',
      evidence: latestCommit?.sha?.slice(0,7) || '—',
    },
    {
      id: 'visual', name: 'Visual QA', role: 'Reference → Actual → Diff',
      state: latestRun?.kind === 'success' ? 'working' : latestRun?.kind === 'infrastructure_blocked' ? 'blocked' : 'waiting',
      detail: latestRun ? `${latestRun.name}: ${latestRun.kind}` : (visualIssue ? `Issue #${visualIssue.number}` : 'No visual run detected'),
      evidence: latestRun?.id ? `run ${latestRun.id}` : '—',
    },
    {
      id: 'watchdog', name: 'Independent Watchdog', role: 'Anti-stall / evidence audit',
      state: watchdogIssue ? 'watching' : 'unknown',
      detail: watchdogIssue ? `Issue #${watchdogIssue.number}: ${watchdogIssue.title}` : 'No watchdog issue detected',
      evidence: watchdogIssue?.updated_at || '—',
    },
    {
      id: 'status', name: 'Project State', role: 'Autonomous status ledger',
      state: statusDoc ? 'active' : 'unknown',
      detail: statusDoc ? statusDoc.split('\n').find(line => line.trim())?.replace(/^#+\s*/, '') || 'Status document present' : 'AUTONOMOUS_STATUS.md missing',
      evidence: statusDoc ? 'docs/AUTONOMOUS_STATUS.md' : '—',
    }
  ];
}
