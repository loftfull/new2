import test from 'node:test';
import assert from 'node:assert/strict';
import { classifyRecency, deriveProjectHealth, normalizeRun } from '../lib/status.mjs';

test('classifyRecency marks fresh commits as moving', () => {
  const now = Date.parse('2026-09-09T14:30:00Z');
  assert.equal(classifyRecency('2026-09-09T14:25:00Z', now), 'moving');
});

test('classifyRecency marks old commits as stalled', () => {
  const now = Date.parse('2026-09-09T14:30:00Z');
  assert.equal(classifyRecency('2026-09-09T13:40:00Z', now), 'stalled');
});

test('deriveProjectHealth prioritizes infrastructure blocked run', () => {
  const health = deriveProjectHealth({
    recency: 'moving',
    latestRun: { conclusion: 'failure', runnerStarted: false },
    blockers: []
  });
  assert.equal(health.code, 'infrastructure_blocked');
});

test('normalizeRun detects no-runner failure', () => {
  const run = normalizeRun(
    { id: 1, name: 'Visual QA', status: 'completed', conclusion: 'failure', html_url: 'x' },
    [{ id: 2, steps: [], runner_id: 0, runner_name: '' }]
  );
  assert.equal(run.runnerStarted, false);
  assert.equal(run.kind, 'infrastructure_blocked');
});
