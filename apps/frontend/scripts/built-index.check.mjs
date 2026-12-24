// The built index.html has no inline <script> (A8): script-src is 'self' only, so an inline
// script would be blocked in the browser. Run after `ng build` (`npm run test:build`), so a new
// inline script fails in CI, not in production. Scripts with src= are fine.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { inlineScripts } from './security-headers.mjs';

const INDEX = new URL('../dist/timeledger/browser/index.html', import.meta.url);

test('the built index.html has no inline script, and loads the app from a file', () => {
  const html = readFileSync(INDEX, 'utf8');
  assert.deepEqual(inlineScripts(html), []);
  assert.match(html, /<script src="main-[A-Za-z0-9]+\.js" type="module"><\/script>/);
});
