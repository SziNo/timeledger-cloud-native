import { Page, expect } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

/** The demo users of the local realm (made from the demo data); every password is "demo". */
function realmEmails(): string[] {
  const realm = JSON.parse(
    readFileSync(join(__dirname, '../../api/dev/keycloak/timeledger-realm.json'), 'utf8'),
  ) as { users: { email: string }[] };
  return realm.users.map((user) => user.email);
}

/**
 * Who signs in where (A8). A test that changes data has a demo user of its own, used by no other
 * test, so the tests can run in parallel and in any order. Tests that only read may share one.
 * The data itself is fresh on every run: apps/scripts/e2e.sh.
 */
function realmUser(email: string): string {
  if (!realmEmails().includes(email)) {
    throw new Error(`${email} is not in the realm: the demo data changed`);
  }
  return email;
}

// Read only.

/** The first user of the realm: enough where the role does not matter. */
export function anyDemoUser(): string {
  return realmEmails()[0];
}

/** A member of Lindqvale Ltd, on three open projects (the reports test). */
export function demoMember(): string {
  return realmUser('zoltan.bramwick@lindqvale.example.com');
}

/** The manager of Lindqvale Ltd: four weeks wait for their decision (the approvals test). */
export function demoManager(): string {
  return realmUser('rita.bramwick@lindqvale.example.com');
}

/** An admin of Lindqvale Ltd (the admin pages test, which changes nothing). */
export function demoAdmin(): string {
  return realmUser('cili.thornaby@lindqvale.example.com');
}

// Each changes data: one test each.

/** A member of Lindqvale Ltd on an open project: adds and deletes an entry (week.spec). */
export function weekEditor(): string {
  return realmUser('kata.yarrowdale@lindqvale.example.com');
}

/** The other admin of Lindqvale Ltd: approves Cili Thornaby's week, no one else's (approvals.spec). */
export function approver(): string {
  return realmUser('tilda.umberlee@lindqvale.example.com');
}

/** An admin of Brackenmoor Consulting Ltd, a tenant no other test uses (admin-changes.spec). */
export function changingAdmin(): string {
  return realmUser('felix.ashcombe@brackenmoor.example.com');
}

/** Opens the app, signs in at Keycloak, and waits until the app shows the user. */
export async function signIn(page: Page, email: string, path = '/'): Promise<void> {
  await page.goto(path);
  await page.waitForURL(/localhost:8180\/realms\/timeledger\//);
  await page.fill('#username', email);
  await page.fill('#password', 'demo');
  await page.click('#kc-login');
  await expect(page.getByTestId('signed-in')).toBeVisible();
}
