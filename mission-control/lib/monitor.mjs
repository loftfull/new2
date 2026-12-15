export function freshnessState(lastSuccessAt, now = Date.now(), staleMs = 30_000) {
  if (!lastSuccessAt) return 'unknown';
  const parsed = Date.parse(lastSuccessAt);
  if (!Number.isFinite(parsed)) return 'unknown';
  return now - parsed <= staleMs ? 'fresh' : 'stale';
}

export function createMonitorState() {
  return {
    github: { lastAttemptAt: null, lastSuccessAt: null },
    agentHud: { status: 'starting', pid: null, lastEventAt: null, lastError: null, restartCount: 0 },
  };
}
