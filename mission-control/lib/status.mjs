export function classifyRecency(iso, now = Date.now()) {
  if (!iso) return 'unknown';
  const age = Math.max(0, now - Date.parse(iso));
  if (age <= 10 * 60_000) return 'moving';
  if (age <= 30 * 60_000) return 'active';
  return 'stalled';
}

export function normalizeRun(run, jobs = []) {
  const runnerStarted = jobs.length > 0 && jobs.some(job =>
    (Array.isArray(job.steps) && job.steps.length > 0) || Number(job.runner_id || 0) > 0 || Boolean(job.runner_name)
  );
  let kind = run?.status || 'unknown';
  if (run?.status === 'completed' && run?.conclusion === 'success') kind = 'success';
  if (run?.status === 'completed' && run?.conclusion === 'failure') {
    kind = runnerStarted ? 'code_failure' : 'infrastructure_blocked';
  }
  return {
    id: run?.id,
    name: run?.name || 'Workflow',
    status: run?.status || 'unknown',
    conclusion: run?.conclusion || null,
    htmlUrl: run?.html_url || null,
    createdAt: run?.created_at || null,
    updatedAt: run?.updated_at || null,
    branch: run?.head_branch || null,
    sha: run?.head_sha || null,
    runnerStarted,
    kind,
  };
}

export function deriveProjectHealth({ recency, latestRun, blockers = [] }) {
  if (latestRun?.kind === 'infrastructure_blocked' || (latestRun?.conclusion === 'failure' && latestRun?.runnerStarted === false)) {
    return { code: 'infrastructure_blocked', label: 'INFRA BLOCKED', severity: 'amber' };
  }
  if (blockers.length) return { code: 'blocked', label: 'BLOCKED', severity: 'red' };
  if (recency === 'stalled') return { code: 'stalled', label: 'STALLED', severity: 'red' };
  if (recency === 'moving') return { code: 'moving', label: 'MOVING', severity: 'green' };
  if (recency === 'active') return { code: 'active', label: 'ACTIVE', severity: 'blue' };
  return { code: 'unknown', label: 'UNKNOWN', severity: 'gray' };
}
