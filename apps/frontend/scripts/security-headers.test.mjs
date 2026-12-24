import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { headers, inlineScripts, nginxConf, originOf } from './security-headers.mjs';

const TEMPLATE = JSON.parse(readFileSync(new URL('../security-headers.json', import.meta.url)));

test('finds inline scripts, and no script with src', () => {
  const html =
    '<head><script src="main.js" type="module"></script></head>' +
    '<body><script>console.log(\'x\');</script><script type="module">y()</script></body>';
  assert.deepEqual(inlineScripts(html), ["console.log('x');", 'y()']);
  assert.deepEqual(
    inlineScripts('<script src="a.js"></script><script defer src="b.js"></script>'),
    [],
  );
});

test('fills the placeholders, and keeps every directive of the file', () => {
  const list = headers(TEMPLATE, { 'identity-provider': ['https://idp.example.com'] });
  const csp = list['Content-Security-Policy'];
  assert.match(csp, /(^|; )script-src 'self'(;|$)/);
  assert.match(csp, /(^|; )connect-src 'self' https:\/\/idp\.example\.com(;|$)/);
  assert.match(csp, /(^|; )frame-ancestors 'none'(;|$)/);
  assert.match(csp, /(^|; )object-src 'none'(;|$)/);
  assert.match(csp, /(^|; )base-uri 'self'(;|$)/);
  assert.doesNotMatch(csp, /\{/);
  assert.equal(list['X-Content-Type-Options'], 'nosniff');
});

test('refuses a placeholder without a value', () => {
  assert.throws(() => headers(TEMPLATE, {}), /identity-provider/);
});

test('takes only the origin of the identity provider, and only https outside localhost', () => {
  assert.equal(originOf('https://idp.example.com/realms/x'), 'https://idp.example.com');
  assert.equal(originOf('http://localhost:8180/realms/timeledger'), 'http://localhost:8180');
  assert.throws(() => originOf('http://idp.example.com/realms/x'), /https/);
});

test('writes nginx lines that apply to every answer', () => {
  assert.equal(nginxConf({ 'X-A': 'b c' }), 'add_header X-A "b c" always;\n');
  assert.throws(() => nginxConf({ 'X-A': 'b"c' }), /escaped/);
});
