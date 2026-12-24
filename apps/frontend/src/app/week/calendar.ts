/**
 * The tenant's calendar in the browser. Dates are ISO strings ("2026-12-21"), never Date objects:
 * a Date is an instant, and the browser would read it in its own time zone. Two rules come from
 * the tenant, never from the browser:
 *
 * - "today" is the date in the tenant's time zone (a member abroad still logs the tenant's days);
 * - the first day of the week is the tenant's setting (ISO: 1 = Monday ... 7 = Sunday), not the
 *   browser's locale.
 */

/** One locale for every word and number on the screen: the interface is English. */
export const UI_LOCALE = 'en-GB';

/** The date in {@code timeZone} at the instant {@code now}. */
export function todayIn(timeZone: string, now: Date = new Date()): string {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(now);
  const part = (type: string) => parts.find((p) => p.type === type)!.value;
  return `${part('year')}-${part('month')}-${part('day')}`;
}

/** Whether {@code value} is a real date written as YYYY-MM-DD. */
export function isIsoDate(value: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return false;
  }
  return toUtc(value).toISOString().slice(0, 10) === value;
}

/** {@code days} later (or earlier): counted in UTC, so no daylight saving change moves it. */
export function addDays(date: string, days: number): string {
  const utc = toUtc(date);
  utc.setUTCDate(utc.getUTCDate() + days);
  return utc.toISOString().slice(0, 10);
}

/** The ISO day of the week: 1 = Monday ... 7 = Sunday. */
export function isoWeekday(date: string): number {
  return toUtc(date).getUTCDay() || 7;
}

/** The first day of the week that holds {@code date}. */
export function weekStartOf(date: string, firstDay: number): string {
  return addDays(date, -((isoWeekday(date) - firstDay + 7) % 7));
}

/** The seven dates of the week that starts on {@code weekStart}. */
export function weekDays(weekStart: string): string[] {
  return Array.from({ length: 7 }, (_, i) => addDays(weekStart, i));
}

/** "Mon 21 Dec": the words and the order from the interface locale, the date as it is. */
export function formatDay(date: string): string {
  return new Intl.DateTimeFormat(UI_LOCALE, {
    timeZone: 'UTC',
    weekday: 'short',
    day: 'numeric',
    month: 'short',
  }).format(toUtc(date));
}

/** "21 – 27 Dec 2026". */
export function formatWeek(weekStart: string): string {
  return new Intl.DateTimeFormat(UI_LOCALE, {
    timeZone: 'UTC',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
  }).formatRange(toUtc(weekStart), toUtc(addDays(weekStart, 6)));
}

/** "21 Dec, 16:05": an instant, on the clock of {@code timeZone} (the tenant's). */
export function formatInstant(instant: string, timeZone: string): string {
  return new Intl.DateTimeFormat(UI_LOCALE, {
    timeZone,
    day: 'numeric',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(instant));
}

function toUtc(date: string): Date {
  return new Date(`${date}T00:00:00Z`);
}
