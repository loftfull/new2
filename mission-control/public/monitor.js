export function monitorChannels(data = {}) {
  const monitor = data.monitor || {};
  const gh = monitor.github || {};
  const ah = monitor.agentHud || {};
  return {
    github: {
      label: `GITHUB ${String(gh.freshness || 'unknown').toUpperCase()}`,
      error: gh.freshness !== 'fresh',
      detail: gh.error || (gh.lastSuccessAt ? `last success ${gh.lastSuccessAt}` : 'no successful GitHub snapshot yet'),
    },
    agentHud: {
      label: `AGENTHUD ${String(ah.status || 'unknown').toUpperCase()}`,
      error: ah.status !== 'connected',
      detail: ah.lastError || (ah.lastEventAt ? `last event ${ah.lastEventAt}` : 'no AgentHUD events yet'),
    },
  };
}
