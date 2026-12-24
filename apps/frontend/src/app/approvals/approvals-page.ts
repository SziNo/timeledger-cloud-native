import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { Router, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { isStale, problemText } from '../http/problem';
import { TenantService } from '../tenant.service';
import { formatDay, formatInstant, formatWeek } from '../week/calendar';
import { formatMinutes } from '../week/duration';
import { ApprovalsApi, Pending, Sheet, SheetState } from './approvals-api';

/**
 * The weeks waiting for the signed-in approver, and one week to decide on. Who may decide is the
 * API's answer ({@code canDecide}); the page only follows it.
 */
@Component({
  selector: 'app-approvals-page',
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatInputModule],
  templateUrl: './approvals-page.html',
  styleUrl: './approvals-page.scss',
})
export class ApprovalsPage {
  private readonly api = inject(ApprovalsApi);
  private readonly tenant = inject(TenantService);
  private readonly router = inject(Router);

  /** From the route (/approvals/{id}); empty for the list alone. */
  readonly id = input<string>();

  protected readonly pending = signal<Pending[] | null>(null);
  protected readonly sheet = signal<Sheet | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly comment = new FormControl('', {
    nonNullable: true,
    validators: Validators.maxLength(1000),
  });

  protected readonly canDecide = computed(() => {
    const sheet = this.sheet();
    return sheet !== null && sheet.canDecide && sheet.status === 'submitted';
  });
  /** The lines grouped by day, in the order of the week. */
  protected readonly days = computed(() => {
    const sheet = this.sheet();
    if (!sheet) {
      return [];
    }
    const dates = [...new Set(sheet.lines.map((line) => line.date))].sort();
    return dates.map((date) => {
      const lines = sheet.lines.filter((line) => line.date === date);
      return {
        date,
        label: formatDay(date),
        lines,
        minutes: lines.reduce((sum, line) => sum + line.minutes, 0),
      };
    });
  });

  protected readonly formatMinutes = formatMinutes;
  protected readonly formatWeek = formatWeek;

  constructor() {
    if (!this.tenant.settings()) {
      this.tenant.load();
    }
    this.loadPending();
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.comment.reset();
        if (id) {
          this.loadSheet(id);
        } else {
          this.sheet.set(null);
        }
      });
    });
  }

  /** "21 Dec, 16:05" in the tenant's time zone. */
  protected formatInstant(instant: string | null): string {
    return instant ? formatInstant(instant, this.tenant.settings()?.timeZone ?? 'UTC') : '';
  }

  protected approve(): void {
    const sheet = this.sheet();
    if (sheet) {
      this.decide(this.api.approve(sheet, this.comment.value), `${sheet.memberName}: approved.`);
    }
  }

  protected reject(): void {
    const sheet = this.sheet();
    if (!sheet) {
      return;
    }
    if (this.comment.value.trim() === '') {
      this.comment.setErrors({ needed: true });
      this.comment.markAsTouched();
      return;
    }
    this.decide(this.api.reject(sheet, this.comment.value), `${sheet.memberName}: rejected.`);
  }

  private decide(call: Observable<SheetState>, done: string): void {
    const sheet = this.sheet();
    this.busy.set(true);
    this.message.set(null);
    call.subscribe({
      next: () => {
        this.busy.set(false);
        this.message.set(done);
        this.loadPending();
        void this.router.navigate(['/approvals']);
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.message.set(problemText(error));
        // Changed or decided by someone else: show the week as it is now.
        if (sheet && (isStale(error) || this.isConflict(error))) {
          this.loadSheet(sheet.id);
          this.loadPending();
        }
      },
    });
  }

  private isConflict(error: unknown): boolean {
    return (error as { status?: number } | null)?.status === 409;
  }

  private loadPending(): void {
    this.api.pending().subscribe({
      next: (pending) => this.pending.set(pending),
      error: (error: unknown) => this.message.set(problemText(error)),
    });
  }

  private loadSheet(id: string): void {
    this.api.sheet(id).subscribe({
      next: (sheet) => {
        if (sheet.id === this.id()) {
          this.sheet.set(sheet);
        }
      },
      error: (error: unknown) => {
        this.sheet.set(null);
        this.message.set(problemText(error));
      },
    });
  }
}
