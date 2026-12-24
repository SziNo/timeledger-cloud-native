import { expect, test } from './fixtures';
import { demoMember, signIn } from './demo';

// Needs the whole local stack (the API with the demo data).
test('a member sees their report and downloads it as CSV', async ({ page }) => {
  await signIn(page, demoMember());
  await page.getByRole('link', { name: 'Reports' }).click();

  // This month so far, per project: the demo member has logged time this month.
  await expect(page.getByTestId('row').first()).toBeVisible();
  await expect(page.getByTestId('bar').first()).toBeVisible();
  await expect(page.getByTestId('total')).toHaveText(/^\d+:\d\d$/);

  // The file comes through the API with the token (a plain link would have none).
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Download CSV' }).click();
  const file = await download;
  expect(file.suggestedFilename()).toMatch(/^timeledger-\d{4}-\d{2}-\d{2}-\d{4}-\d{2}-\d{2}\.csv$/);
  const body = await (await file.createReadStream()).toArray();
  const text = Buffer.concat(body).toString('utf8');
  expect(text.charCodeAt(0)).toBe(0xfeff); // the BOM, for Excel
  expect(text.split('\r\n')[0]).toContain('minutes');
});
