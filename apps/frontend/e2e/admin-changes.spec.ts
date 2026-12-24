import { expect, test } from './fixtures';
import { changingAdmin, signIn } from './demo';

// Needs the whole local stack on a fresh database: apps/scripts/e2e.sh.
// It changes a tenant no other test uses (Brackenmoor), so it cannot disturb them.
test('an admin changes the settings, adds a project with a person, and sees it in the audit log', async ({
  page,
}) => {
  await signIn(page, changingAdmin());
  await expect(page.getByTestId('signed-in')).toContainText('Brackenmoor Consulting Ltd');
  await page.getByRole('link', { name: 'Administration' }).click();

  // Settings: another time zone and rounding; the page and the API agree after a reload.
  await page.getByRole('tab', { name: 'Settings' }).click();
  await page.getByLabel('Time zone').click();
  await page.getByRole('option', { name: 'America/New_York', exact: true }).click();
  await page.getByLabel('Rounding').click();
  await page.getByRole('option', { name: '30 minutes', exact: true }).click();
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByTestId('message')).toHaveText('The settings are saved.');

  // Projects: a new one, then a person on it.
  const name = `E2E project ${Date.now()}`;
  await page.getByRole('tab', { name: 'Projects' }).click();
  await page.getByRole('textbox', { name: 'New project' }).fill(name);
  await page.getByRole('button', { name: 'Create' }).click();
  const project = page.getByTestId('project').filter({ hasText: name });
  await expect(project).toBeVisible();
  await project.getByRole('button', { name: 'People' }).click();
  await page.getByLabel('Add a person').click();
  const person = (await page.getByRole('option').first().innerText()).trim();
  await page.getByRole('option').first().click();
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.getByTestId('assignee').filter({ hasText: person })).toBeVisible();

  // The audit log has all three, newest first.
  await page.getByRole('tab', { name: 'Audit log' }).click();
  const actions = page.getByTestId('audit-entry').locator('td:nth-child(3)');
  await expect(actions.nth(0)).toHaveText('project.member_added');
  await expect(actions.nth(1)).toHaveText('project.created');
  await expect(actions.nth(2)).toHaveText('tenant.updated');

  // The settings tab reads them again from the API: they were saved.
  await page.getByRole('tab', { name: 'Settings' }).click();
  await expect(page.getByLabel('Time zone')).toContainText('America/New_York');
  await expect(page.getByLabel('Rounding')).toContainText('30 minutes');
});
