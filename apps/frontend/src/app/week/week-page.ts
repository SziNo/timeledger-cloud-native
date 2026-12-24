import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { NOW } from '../clock';
import { isStale, problemText } from '../http/problem';
import { TenantService } from '../tenant.service';
import {
  addDays,
  formatDay,
  formatWeek,
  isIsoDate,
  todayIn,
  weekDays,
  weekStartOf,
} from './calendar';
import { formatMinutes, parseDuration } from './duration';
import { Entry, Week, WeekApi } from './week-api';

/** One day of the week, as the table shows it. */
interface DayRow {
  date: string;
  label: string;
  today: boolean;
  entries: Entry[];
  minutes: number;
}

/**
 * A member's week: the entries per day, the totals, and the week's state. The week and "today"
 * follow the tenant (first day, time zone), never the browser. What may be changed is the API's
 * answer ({@code editable}); the buttons only follow it.
 */
@Component({
  selector: 'app-week-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
  ],
  templateUrl: './week-page.html',
  styleUrl: './week-page.scss',
})
export class WeekPage {
  private readonly api = inject(WeekApi);
  private readonly tenant = inject(TenantService);
  private readonly router = inject(Router);
  private readonly now = inject(NOW);

  /** From the route (/week/2026-12-21); empty for the current week. */
  readonly weekStart = input<string>();

  protected readonly week = signal<Week | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly editing = signal<Entry | null>(null);
  /** The day whose row holds the entry form, if any. */
  protected readonly openDay = signal<string | null>(null);

  protected readonly settings = this.tenant.settings;
  protected readonly today = computed(() => {
    const settings = this.settings();
    return settings ? todayIn(settings.timeZone, this.now()) : null;
  });
  protected readonly currentWeek = computed(() => {
    const settings = this.settings();
    const today = this.today();
    return settings && today ? weekStartOf(today, settings.weekStart) : null;
  });
  /** The week on the screen: the route's, if it is a first day of a week; else the current. */
  protected readonly shownWeek = computed(() => {
    const settings = this.settings();
    const asked = this.weekStart();
    if (!settings) {
      return null;
    }
    if (asked && isIsoDate(asked)) {
      return weekStartOf(asked, settings.weekStart);
    }
    return this.currentWeek();
  });

  protected readonly title = computed(() => {
    const week = this.shownWeek();
    return week ? formatWeek(week) : '';
  });
  /** No later weeks: entries after the end of this week are refused anyway. */
  protected readonly isLatestWeek = computed(() => {
    const shown = this.shownWeek();
    const current = this.currentWeek();
    return shown !== null && current !== null && shown >= current;
  });
  protected readonly days = computed<DayRow[]>(() => {
    const week = this.week();
    if (!week) {
      return [];
    }
    return weekDays(week.weekStart).map((date) => ({
      date,
      label: formatDay(date),
      today: date === this.today(),
      entries: week.entries.filter((entry) => entry.date === date),
      minutes: week.days.find((day) => day.date === date)?.minutes ?? 0,
    }));
  });
  protected readonly canSubmit = computed(() => {
    const week = this.week();
    const today = this.today();
    return (
      week !== null &&
      today !== null &&
      ['draft', 'rejected'].includes(week.status) &&
      week.weekStart <= today
    );
  });
  protected readonly canWithdraw = computed(() => this.week()?.status === 'submitted');

  protected readonly form = new FormGroup({
    date: new FormControl('', { nonNullable: true, validators: Validators.required }),
    projectId: new FormControl('', { nonNullable: true, validators: Validators.required }),
    duration: new FormControl('', {
      nonNullable: true,
      validators: [
        Validators.required,
        (control) => (parseDuration(control.value) === null ? { duration: true } : null),
      ],
    }),
    note: new FormControl('', { nonNullable: true, validators: Validators.maxLength(500) }),
  });

  protected readonly formatMinutes = formatMinutes;

  constructor() {
    if (!this.settings()) {
      this.tenant.load();
    }
    // A route date that is not the first day of a week goes to the week's first day.
    effect(() => {
      const asked = this.weekStart();
      const shown = this.shownWeek();
      if (asked && shown && asked !== shown) {
        void this.router.navigate(['/week', shown], { replaceUrl: true });
      }
    });
    effect(() => {
      const shown = this.shownWeek();
      if (shown) {
        untracked(() => this.load(shown));
      }
    });
  }

  protected previousWeek(): string | null {
    const shown = this.shownWeek();
    return shown ? addDays(shown, -7) : null;
  }

  protected nextWeek(): string | null {
    const shown = this.shownWeek();
    return shown ? addDays(shown, 7) : null;
  }

  protected startAdding(date: string): void {
    this.editing.set(null);
    this.openDay.set(date);
    this.form.reset({ date, projectId: this.week()?.projects[0]?.id ?? '' });
  }

  protected startEditing(entry: Entry): void {
    this.editing.set(entry);
    this.openDay.set(entry.date);
    this.form.reset({
      date: entry.date,
      projectId: entry.projectId,
      duration: formatMinutes(entry.minutes),
      note: entry.note,
    });
  }

  protected cancelEditing(): void {
    this.editing.set(null);
    this.openDay.set(null);
    this.form.reset();
  }

  protected save(): void {
    const week = this.week();
    const minutes = parseDuration(this.form.controls.duration.value);
    if (!week || this.form.invalid || minutes === null) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    const body = {
      date: value.date,
      projectId: value.projectId,
      minutes,
      note: value.note.trim() === '' ? null : value.note.trim(),
    };
    const editing = this.editing();
    this.run(
      editing
        ? this.api.change(editing.id, { ...body, version: editing.version })
        : this.api.add(body),
      () => this.cancelEditing(),
    );
  }

  protected remove(entry: Entry): void {
    this.run(this.api.remove(entry), () => {
      if (this.editing()?.id === entry.id) {
        this.cancelEditing();
      }
    });
  }

  protected copyPrevious(): void {
    const shown = this.shownWeek();
    if (shown) {
      this.run(this.api.copyPrevious(shown), (copied) =>
        this.message.set(
          `Copied ${copied.created.length} ${copied.created.length === 1 ? 'entry' : 'entries'}` +
            (copied.skipped.length > 0 ? `, skipped ${copied.skipped.length}.` : '.'),
        ),
      );
    }
  }

  protected submit(): void {
    const shown = this.shownWeek();
    if (shown) {
      this.run(this.api.submit(shown), () => this.message.set('The week is submitted.'));
    }
  }

  protected withdraw(): void {
    const shown = this.shownWeek();
    if (shown) {
      this.run(this.api.withdraw(shown), () => this.message.set('The week is a draft again.'));
    }
  }

  /** One call at a time; afterwards the week is read again, so the totals are the API's. */
  private run<T>(call: Observable<T>, done: (result: T) => void): void {
    const shown = this.shownWeek();
    this.busy.set(true);
    this.message.set(null);
    call.subscribe({
      next: (result) => {
        done(result);
        if (shown) {
          this.load(shown);
        }
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.message.set(problemText(error));
        if (isStale(error) && shown) {
          this.cancelEditing();
          this.load(shown);
        }
      },
    });
  }

  private load(weekStart: string): void {
    this.busy.set(true);
    this.api.week(weekStart).subscribe({
      next: (week) => {
        // An answer for a week that is no longer on the screen is dropped.
        if (week.weekStart === this.shownWeek()) {
          this.week.set(week);
        }
        this.busy.set(false);
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.message.set(problemText(error));
      },
    });
  }
}
