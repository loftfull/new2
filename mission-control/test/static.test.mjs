import test from 'node:test';
import assert from 'node:assert/strict';
import path from 'node:path';
import { resolvePublicPath } from '../lib/static.mjs';

const root = path.resolve('/srv/insta/public');

test('resolvePublicPath keeps normal files inside public root', () => {
  assert.equal(resolvePublicPath(root, '/styles.css'), path.join(root, 'styles.css'));
  assert.equal(resolvePublicPath(root, '/'), path.join(root, 'index.html'));
});

test('resolvePublicPath rejects literal traversal', () => {
  assert.equal(resolvePublicPath(root, '/../secret.txt'), null);
  assert.equal(resolvePublicPath(root, '/a/../../secret.txt'), null);
});

test('resolvePublicPath rejects encoded traversal', () => {
  assert.equal(resolvePublicPath(root, '/%2e%2e/secret.txt'), null);
  assert.equal(resolvePublicPath(root, '/a/%2e%2e/%2e%2e/secret.txt'), null);
});
