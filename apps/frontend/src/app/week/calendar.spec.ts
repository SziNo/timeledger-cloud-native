// The browser's clock is in another time zone than the tenant: Kiritimati is UTC+14 (no daylight
// saving), the tenant is in Los Angeles (UTC-8 in December). The tests run in Node, which reads
// TZ again when it changes; the first test checks that it took effect.
declare const process: { env: Record<string, string | undefined> };
process.env['TZ'] = 'Pacific/Kiritimati';

import {
  addDays,
  formatDay,
  formatWeek,
  isIsoDate,
  isoWeekday,
  todayIn,
  weekDays,
  weekStartOf,
} from './calendar';

// Monday 21 December 2026, 11:00 UTC: Tuesday 01:00 in Kiritimati, Monday 03:00 in Los Angeles.
const NOW = new Date('2026-12-21T11:00:00Z');

describe('the calendar, in a browser in another time zone', () => {
  it('runs in that time zone (otherwise this file proves nothing)', () => {
    expect(NOW.getDate()).toBe(22);
    expect(NOW.getTimezoneOffset()).toBe(-14 * 60);
  });

  it('takes "today" from the tenant time zone, not from the browser', () => {
    expect(todayIn('America/Los_Angeles', NOW)).toBe('2026-12-21');
    expect(todayIn('Europe/Budapest', NOW)).toBe('2026-12-21');
    expect(todayIn('Pacific/Kiritimati', NOW)).toBe('2026-12-22');
  });

  it('starts the week on the tenant day, whatever the locale says', () => {
    // en-GB starts on Monday, en-US on Sunday: neither is asked.
    expect(weekStartOf('2026-12-23', 1)).toBe('2026-12-21');
    expect(weekStartOf('2026-12-23', 7)).toBe('2026-12-20');
    expect(weekStartOf('2026-12-23', 6)).toBe('2026-12-19');
    expect(weekStartOf('2026-12-19', 6)).toBe('2026-12-19');
    expect(weekDays(weekStartOf('2026-12-23', 7)).map(isoWeekday)).toEqual([7, 1, 2, 3, 4, 5, 6]);
  });

  it('counts days without the browser clock, across a daylight saving change', () => {
    expect(addDays('2026-03-28', 1)).toBe('2026-03-29');
    expect(addDays('2026-10-25', 1)).toBe('2026-10-26');
    expect(addDays('2026-12-31', 1)).toBe('2027-01-01');
    expect(addDays('2027-03-01', -1)).toBe('2027-02-28');
    expect(weekDays('2026-12-28')).toEqual([
      '2026-12-28',
      '2026-12-29',
      '2026-12-30',
      '2026-12-31',
      '2027-01-01',
      '2027-01-02',
      '2027-01-03',
    ]);
  });

  it('counts days right in a browser whose clock changes for summer time', () => {
    // Budapest moves its clocks on 29 March 2026: a day counted on the local clock would lose an
    // hour there and land on the day before.
    process.env['TZ'] = 'Europe/Budapest';
    try {
      expect(new Date('2026-03-30T00:00:00Z').getTimezoneOffset()).toBe(-120);
      expect(weekDays('2026-03-23')).toEqual([
        '2026-03-23',
        '2026-03-24',
        '2026-03-25',
        '2026-03-26',
        '2026-03-27',
        '2026-03-28',
        '2026-03-29',
      ]);
      expect(addDays('2026-03-29', 1)).toBe('2026-03-30');
      expect(addDays('2026-10-25', 1)).toBe('2026-10-26');
    } finally {
      process.env['TZ'] = 'Pacific/Kiritimati';
    }
  });

  it('shows the date as it is in a browser west of UTC too', () => {
    // There, midnight UTC is still the day before on the local clock.
    process.env['TZ'] = 'America/Los_Angeles';
    try {
      expect(new Date('2026-12-21T00:00:00Z').getDate()).toBe(20);
      expect(formatDay('2026-12-21')).toBe('Mon 21 Dec');
      expect(isoWeekday('2026-12-21')).toBe(1);
    } finally {
      process.env['TZ'] = 'Pacific/Kiritimati';
    }
  });

  it('shows the date as it is, not shifted by the browser offset', () => {
    expect(formatDay('2026-12-21')).toBe('Mon 21 Dec');
    expect(formatWeek('2026-12-21')).toMatch(/^21\s–\s27 Dec 2026$/);
  });

  it('knows a real date', () => {
    expect(isIsoDate('2026-12-21')).toBe(true);
    expect(isIsoDate('2026-02-30')).toBe(false);
    expect(isIsoDate('21-12-2026')).toBe(false);
    expect(isIsoDate('2026-12-21T00:00')).toBe(false);
  });
});
