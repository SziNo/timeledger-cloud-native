import { Component } from '@angular/core';
import { MatTabsModule } from '@angular/material/tabs';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';

/**
 * The admin pages under one heading. Only admins see the menu item; the API refuses everyone
 * else (403) whatever the browser asks.
 */
@Component({
  selector: 'app-admin-page',
  imports: [MatTabsModule, RouterLink, RouterLinkActive, RouterOutlet],
  template: `
    <h1>Administration</h1>
    <nav mat-tab-nav-bar [tabPanel]="panel" aria-label="Administration">
      @for (tab of tabs; track tab.path) {
        <a
          mat-tab-link
          [routerLink]="tab.path"
          routerLinkActive
          #active="routerLinkActive"
          [active]="active.isActive"
        >
          {{ tab.label }}
        </a>
      }
    </nav>
    <mat-tab-nav-panel #panel class="panel">
      <router-outlet />
    </mat-tab-nav-panel>
  `,
  styles: `
    h1 {
      margin: 0 0 0.5rem;
    }
    .panel {
      display: block;
      padding-top: 1rem;
    }
  `,
})
export class AdminPage {
  protected readonly tabs = [
    { path: 'members', label: 'Members' },
    { path: 'projects', label: 'Projects' },
    { path: 'settings', label: 'Settings' },
    { path: 'audit', label: 'Audit log' },
  ];
}
