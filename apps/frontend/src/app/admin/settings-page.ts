import { Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { isStale, problemText } from '../http/problem';
import { TenantService } from '../tenant.service';
import { UI_LOCALE } from '../week/calendar';
import { AdminApi, ROUNDINGS } from './admin-api';

/** The browser's list of time zones (IANA names), the same names the API accepts. */
export function timeZones(current: string): string[] {
  const zones = Intl.supportedValuesOf('timeZone');
  return zones.includes(current) ? zones : [current, ...zones];
}

/** "Monday" for 1 ... "Sunday" for 7 (ISO), in the interface's words. */
export function dayName(isoDay: number): string {
  // 2026-12-21 is a Monday.
  const date = new Date(Date.UTC(2026, 11, 20 + isoDay));
  return new Intl.DateTimeFormat(UI_LOCALE, { weekday: 'long', timeZone: 'UTC' }).format(date);
}

/**
 * The tenant's settings. The first day of the week is locked once a week has been submitted (the
 * weeks already in the system keep their shape); the API says so in {@code weekStartLocked}.
 */
@Component({
  selector: 'app-settings-page',
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
  ],
  templateUrl: './settings-page.html',
  styleUrl: './admin.scss',
})
export class SettingsPage {
  private readonly api = inject(AdminApi);
  private readonly tenant = inject(TenantService);

  protected readonly settings = this.tenant.settings;
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly roundings = ROUNDINGS;
  protected readonly days = [1, 2, 3, 4, 5, 6, 7].map((day) => ({ day, name: dayName(day) }));
  protected readonly zones = computed(() => timeZones(this.settings()?.timeZone ?? 'UTC'));

  protected readonly form = new FormGroup({
    name: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(200)],
    }),
    timeZone: new FormControl('', { nonNullable: true, validators: Validators.required }),
    weekStart: new FormControl(1, { nonNullable: true }),
    roundingMinutes: new FormControl(15, { nonNullable: true }),
  });

  constructor() {
    // Read again: another admin may have changed them since the app started.
    this.tenant.load();
    effect(() => {
      const settings = this.settings();
      if (settings) {
        untracked(() => {
          this.form.reset({
            name: settings.name,
            timeZone: settings.timeZone,
            weekStart: settings.weekStart,
            roundingMinutes: settings.roundingMinutes,
          });
          if (settings.weekStartLocked) {
            this.form.controls.weekStart.disable();
          } else {
            this.form.controls.weekStart.enable();
          }
        });
      }
    });
  }

  protected save(): void {
    const settings = this.settings();
    if (!settings || this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    this.busy.set(true);
    this.message.set(null);
    this.api
      .changeSettings({
        name: value.name.trim(),
        timeZone: value.timeZone,
        weekStart: value.weekStart,
        roundingMinutes: value.roundingMinutes,
        version: settings.version,
      })
      .subscribe({
        next: (saved) => {
          this.busy.set(false);
          this.tenant.set(saved);
          this.message.set('The settings are saved.');
        },
        error: (error: unknown) => {
          this.busy.set(false);
          this.message.set(problemText(error));
          if (isStale(error)) {
            this.tenant.load();
          }
        },
      });
  }
}
