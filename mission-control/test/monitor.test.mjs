import test from 'node:test';
import assert from 'node:assert/strict';
import { freshnessState, createMonitorState } from '../lib/monitor.mjs';
import { monitorChannels } from '../public/monitor.js';

test('freshnessState marks recent successful refresh as fresh', () => {
  const now = Date.parse('2026-09-09T16:00:00Z');
  assert.equal(freshnessState('2026-09-09T15:59:45Z', now), 'fresh');
});

test('freshnessState marks old or missing refresh as stale/unknown', () => {
  const now = Date.parse('2026-09-09T16:00:00Z');
  assert.equal(freshnessState('2026-09-09T15:58:00Z', now), 'stale');
  assert.equal(freshnessState(null, now), 'unknown');
});

test('createMonitorState returns safe startup state', () => {
  assert.deepEqual(createMonitorState(), {
    github: { lastAttemptAt: null, lastSuccessAt: null },
    agentHud: { status: 'starting', pid: null, lastEventAt: null, lastError: null, restartCount: 0 }
  });
});

test('monitorChannels reports failing channels even when project snapshot is missing', () => {
  const channels = monitorChannels({
    snapshot: null,
    monitor: {
      github: { freshness: 'unknown', error: 'timeout' },
      agentHud: { status: 'error', lastError: 'agenthud missing' }
    }
  });
  assert.deepEqual(channels, {
    github: { label: 'GITHUB UNKNOWN', error: true, detail: 'timeout' },
    agentHud: { label: 'AGENTHUD ERROR', error: true, detail: 'agenthud missing' }
  });
});
