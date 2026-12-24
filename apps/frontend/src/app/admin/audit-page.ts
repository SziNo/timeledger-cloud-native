import { Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { problemText } from '../http/problem';
import { TenantService } from '../tenant.service';
import { formatInstant } from '../week/calendar';
import { AdminApi, AuditEntry } from './admin-api';

/** What changed in the tenant, newest first, 50 at a time (the API pages by id, not by offset). */
@Component({
  selector: 'app-audit-page',
  imports: [MatButtonModule],
  templateUrl: './audit-page.html',
  styleUrl: './admin.scss',
})
export class AuditPage {
  private readonly api = inject(AdminApi);
  private readonly tenant = inject(TenantService);

  protected readonly entries = signal<AuditEntry[] | null>(null);
  protected readonly next = signal<number | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);

  constructor() {
    if (!this.tenant.settings()) {
      this.tenant.load();
    }
    this.more();
  }

  protected more(): void {
    this.busy.set(true);
    this.api.audit(this.next()).subscribe({
      next: (page) => {
        this.busy.set(false);
        this.entries.update((list) => [...(list ?? []), ...page.items]);
        this.next.set(page.next ?? null);
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.message.set(problemText(error));
      },
    });
  }

  protected when(entry: AuditEntry): string {
    return formatInstant(entry.at, this.tenant.settings()?.timeZone ?? 'UTC');
  }

  /** The details as one line of JSON: what the API wrote, shown as text, never as HTML. */
  protected details(entry: AuditEntry): string {
    const text = JSON.stringify(entry.details);
    return text === '{}' || text === undefined ? '' : text;
  }
}
