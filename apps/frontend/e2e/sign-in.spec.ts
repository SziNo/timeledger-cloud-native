import { expect, test } from './fixtures';
import { anyDemoUser, signIn } from './demo';

test('after signing in, the tokens are only in memory', async ({ page }) => {
  // The guard sends the browser to Keycloak; back in the app, signed in.
  await signIn(page, anyDemoUser());
  await page.waitForURL(/\/week$/);

  const storage = await page.evaluate(() => ({
    local: Object.keys(localStorage),
    session: Object.keys(sessionStorage),
  }));
  expect(storage).toEqual({ local: [], session: [] });
});

test('a reload signs in again without a password, through the identity provider', async ({
  page,
}) => {
  await signIn(page, anyDemoUser());

  // A reload empties the memory: the app goes to Keycloak, which still has a session and
  // sends the browser straight back. No login form on the way.
  // Keycloak answers with a redirect at once, so its page never shows: watch the requests.
  const visited: string[] = [];
  page.on('request', (request) => {
    if (request.isNavigationRequest()) {
      visited.push(request.url());
    }
  });
  await page.reload();
  await expect(page.getByTestId('signed-in')).toBeVisible();
  expect(visited.some((url) => url.includes('localhost:8180/realms/timeledger/protocol'))).toBe(
    true,
  );
  await expect(page.locator('#kc-login')).toHaveCount(0);
  expect(await page.evaluate(() => localStorage.length + sessionStorage.length)).toBe(0);
});
