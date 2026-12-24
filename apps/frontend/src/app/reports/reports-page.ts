import { Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { NOW } from '../clock';
import { problemText } from '../http/problem';
import { TenantService } from '../tenant.service';
import { addDays, formatWeek, isIsoDate, todayIn } from '../week/calendar';
import { formatMinutes } from '../week/duration';
import { ReportChart } from './report-chart';
import { Report, ReportQuery, ReportsApi, STATES, State, fileName } from './reports-api';

/** A report covers at most this many days (the API's limit, checked here first). */
export const MAX_DAYS = 366;

/**
 * Logged time over a period, per project, person or week, split by the state of the week; a chart,
 * a table, and the entries as CSV. Which entries a caller sees is the API's decision (members:
 * their own; managers: their projects and people; admins: everything).
 */
@Component({
  selector: 'app-reports-page',
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    ReportChart,
  ],
  templateUrl: './reports-page.html',
  styleUrl: './reports-page.scss',
})
export class ReportsPage {
  private readonly api = inject(ReportsApi);
  private readonly tenant = inject(TenantService);
  private readonly now = inject(NOW);

  protected readonly states = STATES;
  protected readonly report = signal<Report | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);

  protected readonly form = new FormGroup({
    from: new FormControl('', { nonNullable: true }),
    to: new FormControl('', { nonNullable: true }),
    groupBy: new FormControl<ReportQuery['groupBy']>('project', { nonNullable: true }),
    draft: new FormControl(true, { nonNullable: true }),
    submitted: new FormControl(true, { nonNullable: true }),
    approved: new FormControl(true, { nonNullable: true }),
    rejected: new FormControl(true, { nonNullable: true }),
  });

  /** A row's name: a week is shown as its dates, not as its first day. */
  protected readonly names = computed(() => {
    const report = this.report();
    const names = new Map<string, string>();
    for (const row of report?.rows ?? []) {
      names.set(row.key, report?.groupBy === 'week' ? formatWeek(row.key) : row.name);
    }
    return names;
  });

  protected readonly formatMinutes = formatMinutes;

  private started = false;

  constructor() {
    if (!this.tenant.settings()) {
      this.tenant.load();
    }
    // Once the tenant is known: this month so far, in the tenant's time zone.
    effect(() => {
      const settings = this.tenant.settings();
      if (settings && !this.started) {
        this.started = true;
        untracked(() => this.start(settings.timeZone));
      }
    });
  }

  protected show(): void {
    const query = this.query();
    if (query) {
      this.busy.set(true);
      this.message.set(null);
      this.api.report(query).subscribe({
        next: (report) => {
          this.busy.set(false);
          this.report.set(report);
        },
        error: (error: unknown) => {
          this.busy.set(false);
          this.message.set(problemText(error));
        },
      });
    }
  }

  protected download(): void {
    const query = this.query();
    if (!query) {
      return;
    }
    this.busy.set(true);
    this.api.csv(query).subscribe({
      next: (response) => {
        this.busy.set(false);
        const name = fileName(
          response.headers.get('Content-Disposition'),
          `timeledger-${query.from}-${query.to}.csv`,
        );
        const url = URL.createObjectURL(response.body ?? new Blob());
        const link = document.createElement('a');
        link.href = url;
        link.download = name;
        link.click();
        URL.revokeObjectURL(url);
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.message.set(problemText(error));
      },
    });
  }

  protected stateMinutes(byState: Record<string, number>, state: string): string {
    return formatMinutes(byState[state] ?? 0);
  }

  /** The form as a query, or null with a message if it cannot be one. */
  private query(): ReportQuery | null {
    const value = this.form.getRawValue();
    if (!isIsoDate(value.from) || !isIsoDate(value.to)) {
      this.message.set('Choose a start and an end date.');
      return null;
    }
    if (value.to < value.from) {
      this.message.set('The end date is before the start date.');
      return null;
    }
    if (addDays(value.from, MAX_DAYS - 1) < value.to) {
      this.message.set(`A report covers at most ${MAX_DAYS} days.`);
      return null;
    }
    const states = STATES.filter((state: State) => value[state]);
    if (states.length === 0) {
      this.message.set('Choose at least one state.');
      return null;
    }
    return {
      from: value.from,
      to: value.to,
      groupBy: value.groupBy,
      // Every state is the API's default: the URL stays short.
      states: states.length === STATES.length ? [] : states,
    };
  }

  private start(timeZone: string): void {
    const today = todayIn(timeZone, this.now());
    this.form.patchValue({ from: `${today.slice(0, 8)}01`, to: today });
    this.show();
  }
}
