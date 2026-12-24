import { expect, test } from './fixtures';
import { approver, demoManager, signIn } from './demo';

// Needs the whole local stack on a fresh database: apps/scripts/e2e.sh.
test('a manager opens a week waiting for them, and cannot reject it without a reason', async ({
  page,
}) => {
  await signIn(page, demoManager());
  await page.getByRole('link', { name: 'Approvals' }).click();

  const pending = page.getByTestId('pending');
  await expect(pending.first()).toBeVisible();
  await pending.first().click();

  await expect(page).toHaveURL(/\/approvals\/[0-9a-f-]{36}$/);
  await expect(page.getByTestId('status')).toHaveText('submitted');
  await expect(page.getByTestId('sheet-total')).toHaveText(/^\d+:\d\d$/);

  await page.getByRole('button', { name: 'Reject' }).click();
  await expect(page.getByText('Write why the week is rejected.')).toBeVisible();
  await expect(page.getByTestId('status')).toHaveText('submitted');
});

test('an admin approves the week of the other admin, and it waits no more', async ({ page }) => {
  await signIn(page, approver());
  await page.getByRole('link', { name: 'Approvals' }).click();

  // An admin may decide on any week but their own; Cili Thornaby's waits for them.
  const pending = page.getByTestId('pending');
  const week = pending.filter({ hasText: 'Cili Thornaby' });
  await expect(week).toHaveCount(1);
  const before = await pending.count();
  await week.click();
  await expect(page.getByTestId('status')).toHaveText('submitted');

  await page.getByRole('button', { name: 'Approve' }).click();

  await expect(page.getByTestId('message')).toHaveText('Cili Thornaby: approved.');
  await expect(week).toHaveCount(0);
  await expect(pending).toHaveCount(before - 1);
});
