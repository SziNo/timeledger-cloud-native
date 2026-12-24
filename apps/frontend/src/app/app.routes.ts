import { Routes, UrlMatchResult, UrlSegment } from '@angular/router';
import { autoLoginPartialRoutesGuard } from 'angular-auth-oidc-client';

/**
 * `/approvals` and `/approvals/:id` as ONE route, so moving between them keeps the same page: after
 * a decision the page goes back to the list and shows "approved". With two routes, Angular would
 * build a new page there, and the message would be lost (found by the browser test, A8).
 */
export function approvalsMatcher(segments: UrlSegment[]): UrlMatchResult | null {
  if (segments[0]?.path !== 'approvals' || segments.length > 2) {
    return null;
  }
  return segments.length === 2
    ? { consumed: segments, posParams: { id: segments[1] } }
    : { consumed: segments };
}

/**
 * Every page needs a signed-in user: without tokens in memory (a new tab, a reload), the guard
 * sends the browser to the identity provider, which still has a session and sends it straight
 * back. Which pages a role sees is decided by the API (403); the menu only hides the others.
 */
export const routes: Routes = [
  {
    path: '',
    canActivateChild: [autoLoginPartialRoutesGuard],
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'week' },
      // Each page is its own chunk: the first load carries the frame and the sign-in only.
      { path: 'week', loadComponent: () => import('./week/week-page').then((m) => m.WeekPage) },
      {
        path: 'week/:weekStart',
        loadComponent: () => import('./week/week-page').then((m) => m.WeekPage),
      },
      {
        matcher: approvalsMatcher,
        loadComponent: () => import('./approvals/approvals-page').then((m) => m.ApprovalsPage),
      },
      {
        path: 'reports',
        loadComponent: () => import('./reports/reports-page').then((m) => m.ReportsPage),
      },
      {
        path: 'admin',
        loadComponent: () => import('./admin/admin-page').then((m) => m.AdminPage),
        children: [
          { path: '', pathMatch: 'full', redirectTo: 'members' },
          {
            path: 'members',
            loadComponent: () => import('./admin/members-page').then((m) => m.MembersPage),
          },
          {
            path: 'projects',
            loadComponent: () => import('./admin/projects-page').then((m) => m.ProjectsPage),
          },
          {
            path: 'settings',
            loadComponent: () => import('./admin/settings-page').then((m) => m.SettingsPage),
          },
          {
            path: 'audit',
            loadComponent: () => import('./admin/audit-page').then((m) => m.AuditPage),
          },
        ],
      },
      { path: '**', redirectTo: 'week' },
    ],
  },
];
