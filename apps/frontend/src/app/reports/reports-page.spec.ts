// The browser is in Kiritimati (UTC+14), the tenant in Los Angeles: see calendar.spec.ts.
declare const process: { env: Record<string, string | undefined> };
process.env['TZ'] = 'Pacific/Kiritimati';

import { HttpHeaders, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { NOW } from '../clock';
import { TenantSettings } from '../tenant.service';
import { Report, fileName } from './reports-api';
import { ReportsPage } from './reports-page';

// 1 January 2027, 06:00 UTC: still 31 December 2026 in Los Angeles; 1 January in the browser.
const NOW_INSTANT = new Date('2027-01-01T06:00:00Z');

const SETTINGS: TenantSettings = {
  name: 'Example Ltd',
  roundingMinutes: 15,
  timeZone: 'America/Los_Angeles',
  version: 1,
  weekStart: 1,
  weekStartLocked: true,
};

const STATES = ['draft', 'submitted', 'approved', 'rejected'];

function report(changes: Partial<Report> = {}): Report {
  return {
    from: '2026-12-01',
    to: '2026-12-31',
    groupBy: 'project',
    states: STATES,
    rows: [
      {
        key: 'p1',
        name: 'Harbour app',
        minutes: 600,
        byState: { draft: 0, submitted: 120, approved: 480, rejected: 0 },
      },
      {
        key: 'p2',
        name: 'Data warehouse',
        minutes: 300,
        byState: { draft: 300, submitted: 0, approved: 0, rejected: 0 },
      },
    ],
    total: { minutes: 900, byState: { draft: 300, submitted: 120, approved: 480, rejected: 0 } },
    ...changes,
  };
}

describe('ReportsPage', () => {
  let fixture: ComponentFixture<ReportsPage>;
  let http: HttpTestingController;
  let page: HTMLElement;

  async function open(answer: Report = report()): Promise<void> {
    fixture = TestBed.createComponent(ReportsPage);
    page = fixture.nativeElement as HTMLElement;
    http.expectOne('/api/tenant').flush(SETTINGS);
    await fixture.whenStable();
    http.expectOne((r) => r.url === '/api/reports').flush(answer);
    await fixture.whenStable();
  }

  function button(text: string): HTMLButtonElement {
    return [...page.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)!;
  }

  async function setInput(index: number, value: string): Promise<void> {
    const input = page.querySelectorAll<HTMLInputElement>('form input[type=date]')[index];
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: NOW, useValue: () => NOW_INSTANT },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('starts with this month so far, in the tenant time zone', async () => {
    fixture = TestBed.createComponent(ReportsPage);
    http.expectOne('/api/tenant').flush(SETTINGS);
    await fixture.whenStable();
    const request = http.expectOne((r) => r.url === '/api/reports');
    // December in Los Angeles, although the browser is already in January.
    expect(request.request.params.get('from')).toBe('2026-12-01');
    expect(request.request.params.get('to')).toBe('2026-12-31');
    expect(request.request.params.get('groupBy')).toBe('project');
    expect(request.request.params.has('status')).toBe(false);
    request.flush(report());
  });

  it('shows each row by state, and the totals per state', async () => {
    await open();
    const rows = page.querySelectorAll('[data-testid=row]');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Harbour app');
    expect(rows[0].textContent).toContain('8:00');
    expect(page.querySelector('[data-testid=total-approved]')?.textContent?.trim()).toBe('8:00');
    expect(page.querySelector('[data-testid=total]')?.textContent).toBe('15:00');
  });

  it('draws a bar per row, split by state, longest row the full width', async () => {
    await open();
    const bars = page.querySelectorAll('[data-testid=bar]');
    expect(bars.length).toBe(2);
    const first = [...bars[0].querySelectorAll('rect')];
    expect(first.map((r) => r.getAttribute('data-state'))).toEqual(['submitted', 'approved']);
    const width = (rect: Element) => Number(rect.getAttribute('width'));
    const second = bars[1].querySelector('rect')!;
    // The longest row fills the bar area (720 wide, 180 for the names, 64 for the totals).
    expect(width(first[0]) + width(first[1])).toBeCloseTo(720 - 180 - 64);
    // 300 of 600 minutes: half of the longest bar.
    expect(width(second)).toBeCloseTo((width(first[0]) + width(first[1])) / 2);
    expect(page.querySelector('[data-testid=chart] title')?.textContent).toContain('per project');
  });

  it('asks only for the states chosen', async () => {
    await open();
    page.querySelectorAll<HTMLInputElement>('mat-checkbox input')[0].click(); // draft off
    await fixture.whenStable();
    button('Show').click();
    const request = http.expectOne((r) => r.url === '/api/reports');
    expect(request.request.params.getAll('status')).toEqual(['submitted', 'approved', 'rejected']);
  });

  it('shows weeks as their dates', async () => {
    await open(
      report({
        groupBy: 'week',
        rows: [
          {
            key: '2026-12-14',
            name: '2026-12-14',
            minutes: 60,
            byState: { draft: 60, submitted: 0, approved: 0, rejected: 0 },
          },
        ],
      }),
    );
    expect(page.querySelector('[data-testid=row] th')?.textContent).toMatch(/14\s–\s20 Dec 2026/);
  });

  it('checks the period before asking', async () => {
    await open();
    await setInput(0, '2025-01-01');
    await setInput(1, '2026-12-31');
    button('Show').click();
    await fixture.whenStable();
    http.expectNone((r) => r.url === '/api/reports');
    expect(page.querySelector('[data-testid=message]')?.textContent).toBe(
      'A report covers at most 366 days.',
    );

    await setInput(1, '2024-12-31');
    button('Show').click();
    await fixture.whenStable();
    expect(page.querySelector('[data-testid=message]')?.textContent).toBe(
      'The end date is before the start date.',
    );
  });

  it('downloads the CSV through the API, with its file name', async () => {
    await open();
    const created = vi.fn(() => 'blob:report');
    const revoked = vi.fn();
    Object.assign(URL, { createObjectURL: created, revokeObjectURL: revoked });
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      expect(this.download).toBe('timeledger-2026-12-01-2026-12-31.csv');
      expect(this.href).toBe('blob:report');
    });

    button('Download CSV').click();
    const request = http.expectOne((r) => r.url === '/api/reports/entries.csv');
    expect(request.request.responseType).toBe('blob');
    request.flush(new Blob(['a,b\r\n']), {
      headers: new HttpHeaders({
        'Content-Disposition': 'attachment; filename="timeledger-2026-12-01-2026-12-31.csv"',
      }),
    });

    expect(click).toHaveBeenCalledTimes(1);
    expect(revoked).toHaveBeenCalledWith('blob:report');
    click.mockRestore();
  });
});

describe('the CSV file name', () => {
  it('takes a plain name, never a path', () => {
    expect(fileName('attachment; filename="a-1.csv"', 'x.csv')).toBe('a-1.csv');
    expect(fileName('attachment; filename=a.csv', 'x.csv')).toBe('a.csv');
    expect(fileName('attachment; filename="../../etc/passwd"', 'x.csv')).toBe('x.csv');
    expect(fileName(null, 'x.csv')).toBe('x.csv');
  });
});
