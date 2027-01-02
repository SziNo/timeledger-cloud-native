import { expect, test } from './fixtures';
import { demoMember, signIn } from './demo';

/** The ISO date `days` days before `date`. */
function daysBefore(date: string, days: number): string {
  const utc = new Date(`${date}T00:00:00Z`);
  utc.setUTCDate(utc.getUTCDate() - days);
  return utc.toISOString().slice(0, 10);
}

// Needs the whole local stack (the API with the demo data).
test('a member sees their report and downloads it as CSV', async ({ page }) => {
  await signIn(page, demoMember());
  await page.getByRole('link', { name: 'Reports' }).click();

  // The page opens with this month so far. In the first days of a month that can be empty: the demo data
  // ends on this week's Wednesday. So the test asks for the last four weeks, which always have time in them.
  const from = page.getByLabel('From', { exact: true });
  await expect(from).toHaveValue(/^\d{4}-\d{2}-01$/);
  await from.fill(daysBefore(await page.getByLabel('To', { exact: true }).inputValue(), 28));
  await page.getByRole('button', { name: 'Show' }).click();

  // Per project.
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
