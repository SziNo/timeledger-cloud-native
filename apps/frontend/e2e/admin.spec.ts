import { expect, test } from './fixtures';
import { demoAdmin, signIn } from './demo';

// Needs the whole local stack. It changes nothing: the tenant's settings are shared by every
// other test. Tests that change data come with a fresh database in A8.
test('an admin sees the members, projects, settings and the audit log', async ({ page }) => {
  await signIn(page, demoAdmin());
  await page.getByRole('link', { name: 'Administration' }).click();

  await expect(page).toHaveURL(/\/admin\/members$/);
  await expect(page.getByTestId('member').first()).toBeVisible();
  await expect(page.getByTestId('member').filter({ hasText: '(you)' })).toHaveCount(1);

  await page.getByRole('tab', { name: 'Projects' }).click();
  await expect(page.getByTestId('project').first()).toBeVisible();
  await page.getByTestId('project').first().getByRole('button', { name: 'People' }).click();
  await expect(page.getByTestId('assignee').first()).toBeVisible();

  await page.getByRole('tab', { name: 'Settings' }).click();
  await expect(page.getByLabel('Company name')).toHaveValue('Lindqvale Ltd');
  // The demo data has submitted weeks, so the first day of the week is locked.
  await expect(page.getByTestId('week-start-locked')).toBeVisible();

  await page.getByRole('tab', { name: 'Audit log' }).click();
  await expect(page.getByTestId('audit-entry').first()).toBeVisible();
});
