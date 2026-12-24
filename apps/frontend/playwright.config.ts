import { defineConfig, devices } from '@playwright/test';

/**
 * Browser tests against the whole local stack of apps/compose.yaml, through the web edge:
 * the production build behind nginx with the real security headers, as CloudFront will serve it.
 * Run them on a fresh database: `apps/scripts/e2e.sh` (A8).
 */
export default defineConfig({
  testDir: 'e2e',
  forbidOnly: !!process.env['CI'],
  retries: 0,
  reporter: process.env['CI'] ? 'github' : 'list',
  // The stack is new for every run, so the API answers its first requests cold, with half a CPU,
  // while every worker signs in at once: measured up to 5.4 s (A8). Warm, they take 0.1-0.4 s.
  expect: { timeout: 10_000 },
  use: {
    baseURL: 'http://localhost:8000',
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});
