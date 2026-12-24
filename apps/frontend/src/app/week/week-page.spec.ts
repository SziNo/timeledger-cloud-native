// The browser is in Kiritimati (UTC+14), the tenant in Los Angeles: see calendar.spec.ts.
declare const process: { env: Record<string, string | undefined> };
process.env['TZ'] = 'Pacific/Kiritimati';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { TenantSettings } from '../tenant.service';
import { Week } from './week-api';
import { NOW } from '../clock';
import { WeekPage } from './week-page';

// Monday 21 December 2026, 03:00 in Los Angeles; already Tuesday 22 December in the browser.
const NOW_INSTANT = new Date('2026-12-21T11:00:00Z');

const SETTINGS: TenantSettings = {
  name: 'Example Ltd',
  roundingMinutes: 15,
  timeZone: 'America/Los_Angeles',
  version: 1,
  weekStart: 7, // Sunday
  weekStartLocked: true,
};

const PROJECT = { id: '00000000-0000-0000-0000-0000000000a1', name: 'Harbour app' };

function week(weekStart: string, changes: Partial<Week> = {}): Week {
  return {
    weekStart,
    status: 'draft',
    editable: true,
    comment: null,
    totalMinutes: 90,
    days: [{ date: weekStart, minutes: 90 }],
    entries: [
      {
        id: '00000000-0000-0000-0000-0000000000e1',
        date: weekStart,
        minutes: 90,
        note: 'Planning',
        projectId: PROJECT.id,
        projectName: PROJECT.name,
        version: 3,
      },
    ],
    projects: [PROJECT],
    ...changes,
  };
}

describe('WeekPage', () => {
  let fixture: ComponentFixture<WeekPage>;
  let http: HttpTestingController;
  let page: HTMLElement;

  async function open(weekStart?: string): Promise<void> {
    fixture = TestBed.createComponent(WeekPage);
    if (weekStart) {
      fixture.componentRef.setInput('weekStart', weekStart);
    }
    page = fixture.nativeElement as HTMLElement;
    http.expectOne('/api/tenant').flush(SETTINGS);
    await fixture.whenStable();
  }

  async function answer(body: Week): Promise<void> {
    http.expectOne(`/api/weeks/${body.weekStart}`).flush(body);
    await fixture.whenStable();
  }

  function button(text: string): HTMLButtonElement | undefined {
    return [...page.querySelectorAll('button')].find((b) => b.textContent?.trim() === text);
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: NOW, useValue: () => NOW_INSTANT },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('shows the tenant week: from its first day, with "today" in its time zone', async () => {
    await open();
    // The current week starts on Sunday 20 December (the tenant), not Monday (the locale).
    await answer(week('2026-12-20'));

    const rows = [...page.querySelectorAll('tbody tr')];
    expect(rows.map((row) => row.getAttribute('data-date'))).toEqual([
      '2026-12-20',
      '2026-12-21',
      '2026-12-22',
      '2026-12-23',
      '2026-12-24',
      '2026-12-25',
      '2026-12-26',
    ]);
    expect(rows[0].querySelector('th')?.textContent).toContain('Sun 20 Dec');
    // Monday in Los Angeles, although the browser is already on Tuesday.
    expect(page.querySelector('tr.today')?.getAttribute('data-date')).toBe('2026-12-21');
    expect(page.querySelector('[data-testid=week-total]')?.textContent).toBe('1:30');
  });

  it('goes back but not past the current week', async () => {
    await open();
    await answer(week('2026-12-20'));

    expect(button('Next')?.disabled).toBe(true);
    const previous = [...page.querySelectorAll('a')].find(
      (a) => a.textContent?.trim() === 'Previous',
    );
    expect(previous?.getAttribute('href')).toBe('/week/2026-12-13');
  });

  it('turns a date in the middle of a week into the week', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    await open('2026-12-16');
    await answer(week('2026-12-13'));

    expect(navigate).toHaveBeenCalledWith(['/week', '2026-12-13'], { replaceUrl: true });
    expect(page.querySelector('[data-testid=week-range]')?.textContent).toMatch(
      /^13\s–\s19 Dec 2026$/,
    );
  });

  it('adds an entry with the minutes the person typed, then reads the week again', async () => {
    await open();
    await answer(week('2026-12-20'));

    page.querySelector<HTMLButtonElement>('tr[data-date="2026-12-22"] button.add')!.click();
    await fixture.whenStable();
    const inputs = page.querySelectorAll<HTMLInputElement>('form input');
    inputs[0].value = '1,5';
    inputs[0].dispatchEvent(new Event('input'));
    inputs[1].value = '  Review  ';
    inputs[1].dispatchEvent(new Event('input'));
    button('Save')!.click();

    const post = http.expectOne({ method: 'POST', url: '/api/entries' });
    expect(post.request.body).toEqual({
      date: '2026-12-22',
      projectId: PROJECT.id,
      minutes: 90,
      note: 'Review',
    });
    post.flush({});
    await answer(week('2026-12-20', { totalMinutes: 180 }));
    expect(page.querySelector('[data-testid=week-total]')?.textContent).toBe('3:00');
  });

  it('does not send a duration it cannot read', async () => {
    await open();
    await answer(week('2026-12-20'));

    page.querySelector<HTMLButtonElement>('button.add')!.click();
    await fixture.whenStable();
    const duration = page.querySelector<HTMLInputElement>('form input')!;
    duration.value = '25:00';
    duration.dispatchEvent(new Event('input'));
    button('Save')!.click();
    await fixture.whenStable();

    http.expectNone('/api/entries');
    expect(page.querySelector('mat-error')?.textContent).toContain('one day at most');
  });

  it('changes an entry with the version it read', async () => {
    await open();
    await answer(week('2026-12-20'));

    button('Edit')!.click();
    await fixture.whenStable();
    button('Save')!.click();

    const put = http.expectOne('/api/entries/00000000-0000-0000-0000-0000000000e1');
    expect(put.request.body).toEqual({
      date: '2026-12-20',
      projectId: PROJECT.id,
      minutes: 90,
      note: 'Planning',
      version: 3,
    });
  });

  it('reads the week again when someone else changed it first', async () => {
    await open();
    await answer(week('2026-12-20'));

    button('Delete')!.click();
    http.expectOne('/api/entries/00000000-0000-0000-0000-0000000000e1?version=3').flush(
      {
        type: 'urn:timeledger:problem:stale',
        title: 'Conflict',
        detail: 'Someone else changed this in the meantime. Load it again and retry.',
      },
      { status: 409, statusText: 'Conflict' },
    );
    await answer(week('2026-12-20', { entries: [], totalMinutes: 0, days: [] }));

    expect(page.querySelector('[data-testid=message]')?.textContent).toContain('Someone else');
    expect(page.querySelectorAll('[data-testid=entry]').length).toBe(0);
  });

  it('shows a rule the API refused with, and its field', async () => {
    await open();
    await answer(week('2026-12-20'));

    button('Copy previous week')!.click();
    http.expectOne('/api/weeks/2026-12-20/copy-previous').flush(
      {
        type: 'urn:timeledger:problem:week-locked',
        title: 'Conflict',
        detail: 'This week is submitted and cannot be changed.',
      },
      { status: 409, statusText: 'Conflict' },
    );
    await fixture.whenStable();

    expect(page.querySelector('[data-testid=message]')?.textContent).toBe(
      'This week is submitted and cannot be changed.',
    );
  });

  it('offers no change in a submitted week, only to withdraw it', async () => {
    await open();
    await answer(week('2026-12-20', { status: 'submitted', editable: false }));

    expect(button('Edit')).toBeUndefined();
    expect(button('Delete')).toBeUndefined();
    expect(page.querySelector('button.add')).toBeNull();
    expect(button('Copy previous week')).toBeUndefined();
    expect(button('Submit week')).toBeUndefined();

    button('Withdraw')!.click();
    http.expectOne({ method: 'POST', url: '/api/weeks/2026-12-20/withdraw' }).flush({});
    await answer(week('2026-12-20'));
    expect(page.querySelector('[data-testid=status]')?.textContent).toBe('draft');
    expect(button('Submit week')).toBeDefined();
  });

  it('shows why a week was rejected', async () => {
    await open();
    await answer(week('2026-12-20', { status: 'rejected', comment: 'Tuesday is missing.' }));

    expect(page.querySelector('[data-testid=comment]')?.textContent).toContain(
      'Tuesday is missing.',
    );
    expect(button('Submit week')).toBeDefined();
  });
});
