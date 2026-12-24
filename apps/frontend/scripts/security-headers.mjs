#!/usr/bin/env node
// Makes the security headers of one build for one environment, from security-headers.json:
//
//   node scripts/security-headers.mjs <dist/browser> <out dir>
//
// - The build must have no inline <script>: script-src is 'self' only, so an inline script
//   would be blocked in the browser. The script stops on one, so it fails in CI, not in production
//   (A8: autoCsp is off; its inline loader made the policy change with every build).
// - {identity-provider}: the origin of the OIDC issuer in the build's config.json (the discovery
//   and token calls go there). config.json is per environment, so the policy follows it.
//
// It writes <out dir>/headers.json (name -> value, for the CloudFront response headers policy)
// and <out dir>/security-headers.conf (nginx, for the local edge). It stops on anything it does
// not understand rather than write a weaker policy.
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const INLINE_SCRIPT = /<script(\s[^>]*)?>([\s\S]*?)<\/script>/gi;

/** The inline scripts of a page (a script with src= is not inline). */
export function inlineScripts(html) {
  return [...html.matchAll(INLINE_SCRIPT)]
    .filter(([, attributes = '']) => !/\ssrc\s*=/i.test(attributes))
    .map(([, , body]) => body);
}

/** The origin of a URL ("https://idp.example.com/realms/x" -> "https://idp.example.com"). */
export function originOf(url) {
  const parsed = new URL(url);
  if (parsed.protocol !== 'https:' && parsed.hostname !== 'localhost') {
    throw new Error(`the identity provider must use https: ${url}`);
  }
  return parsed.origin;
}

/** The headers, name -> value, with the placeholders filled in. */
export function headers(template, values) {
  const csp = Object.entries(template.contentSecurityPolicy).map(([directive, sources]) => {
    const filled = sources.flatMap((source) => {
      const match = /^\{(.+)\}$/.exec(source);
      if (!match) {
        return [source];
      }
      const value = values[match[1]];
      if (value === undefined) {
        throw new Error(`no value for ${source} in ${directive}`);
      }
      return value;
    });
    return `${directive} ${filled.join(' ')}`.trim();
  });
  return { 'Content-Security-Policy': csp.join('; '), ...template.headers };
}

/** The nginx lines: on every answer ("always"), the same as a response headers policy. */
export function nginxConf(list) {
  return (
    Object.entries(list)
      .map(([name, value]) => {
        if (/["\\\n]/.test(value)) {
          throw new Error(`${name} has a character nginx would need escaped`);
        }
        return `add_header ${name} "${value}" always;`;
      })
      .join('\n') + '\n'
  );
}

/** The headers the API's own answers must not bring a second time (the edge sets them). */
export function nginxHide(list) {
  return (
    Object.keys(list)
      .map((name) => `proxy_hide_header ${name};`)
      .join('\n') + '\n'
  );
}

function main([browserDir, outDir]) {
  if (!browserDir || !outDir) {
    throw new Error('usage: security-headers.mjs <dist/browser> <out dir>');
  }
  const config = JSON.parse(readFileSync(join(browserDir, 'config.json'), 'utf8'));
  const here = fileURLToPath(new URL('..', import.meta.url));
  const template = JSON.parse(readFileSync(join(here, 'security-headers.json'), 'utf8'));
  const html = readFileSync(join(browserDir, 'index.html'), 'utf8');
  const inline = inlineScripts(html);
  if (inline.length > 0) {
    throw new Error(
      `index.html has ${inline.length} inline <script>; script-src 'self' would block it: ` +
        inline.map((body) => JSON.stringify(body.trim().slice(0, 60))).join(', '),
    );
  }
  const list = headers(template, { 'identity-provider': [originOf(config.authority)] });
  writeFileSync(join(outDir, 'headers.json'), JSON.stringify(list, null, 2) + '\n');
  writeFileSync(join(outDir, 'security-headers.conf'), nginxConf(list));
  writeFileSync(join(outDir, 'hide-api-headers.conf'), nginxHide(list));
  console.log(list['Content-Security-Policy']);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  main(process.argv.slice(2));
}
