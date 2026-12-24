import { expect, test as base } from '@playwright/test';

/** One Content Security Policy violation, as the browser reported it. */
export interface Violation {
  page: string;
  directive: string;
  blocked: string;
  sample: string;
}

/**
 * Every browser test runs with this: it collects each `securitypolicyviolation` event of every
 * page the test opens (the app and the sign-in pages), across navigations, and a test passes
 * only when there was none. The policy comes from the edge's headers, as in production.
 */
export const test = base.extend<{ violations: Violation[] }>({
  violations: [
    async ({ page }, use) => {
      const violations: Violation[] = [];
      await page.exposeBinding('__reportViolation', (_source, violation: Violation) => {
        violations.push(violation);
      });
      await page.addInitScript(() => {
        document.addEventListener('securitypolicyviolation', (event) => {
          const report = (window as unknown as { __reportViolation: (v: unknown) => void })
            .__reportViolation;
          report({
            page: event.documentURI,
            directive: event.effectiveDirective,
            blocked: event.blockedURI,
            sample: event.sample,
          });
        });
      });
      await use(violations);
      expect(violations, 'Content Security Policy violations').toEqual([]);
    },
    { auto: true },
  ],
});

export { expect };
