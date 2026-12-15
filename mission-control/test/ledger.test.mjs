import test from 'node:test';
import assert from 'node:assert/strict';
import { classifyRecency } from '../lib/status.mjs';

test('project ledger timestamp participates in stale detection', () => {
  const now = Date.parse('2026-09-09T15:30:00Z');
  assert.equal(classifyRecency('2026-09-09T15:25:00Z', now), 'moving');
  assert.equal(classifyRecency('2026-09-09T14:40:00Z', now), 'stalled');
});
