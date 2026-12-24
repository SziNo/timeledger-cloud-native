import { Page } from '@playwright/test';
import { expect, test } from './fixtures';
import { signIn, weekEditor } from './demo';

// Needs the whole local stack on a fresh database: apps/scripts/e2e.sh.

/** Minutes from the "7:30" the page shows. */
async function total(page: Page): Promise<number> {
  const [hours, minutes] = (await page.getByTestId('week-total').innerText()).split(':');
  return Number(hours) * 60 + Number(minutes);
}

test('a member adds an entry to this week and deletes it again', async ({ page }) => {
  await signIn(page, weekEditor());
  await page.waitForURL(/\/week$/);

  // The demo tenant starts its weeks on Monday; this week is a draft.
  const rows = page.locator('tbody tr');
  await expect(rows).toHaveCount(7);
  await expect(rows.first().locator('th')).toContainText('Mon');
  await expect(page.getByTestId('status')).toHaveText('draft');
  const before = await total(page);

  // The first day of the week has always started, so an entry there is allowed.
  const note = `e2e ${Date.now()}`;
  await rows.first().getByRole('button', { name: 'Add' }).click();
  await page.getByLabel('Duration').fill('0:20');
  await page.getByLabel('Note').fill(note);
  await page.getByRole('button', { name: 'Save' }).click();

  // The API rounds to the tenant's 15 minutes.
  const entry = page.getByTestId('entry').filter({ hasText: note });
  await expect(entry).toContainText('0:15');
  await expect.poll(() => total(page)).toBe(before + 15);

  await entry.getByRole('button', { name: 'Delete' }).click();
  await expect(entry).toHaveCount(0);
  await expect.poll(() => total(page)).toBe(before);
});
