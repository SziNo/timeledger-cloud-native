// The browser is in Kiritimati (UTC+14), the tenant in Budapest: see calendar.spec.ts.
declare const process: { env: Record<string, string | undefined> };
process.env['TZ'] = 'Pacific/Kiritimati';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { TenantSettings } from '../tenant.service';
import { Pending, Sheet } from './approvals-api';
import { ApprovalsPage } from './approvals-page';

const SETTINGS: TenantSettings = {
  name: 'Example Ltd',
  roundingMinutes: 15,
  timeZone: 'Europe/Budapest',
  version: 1,
  weekStart: 1,
  weekStartLocked: true,
};

const ID = '00000000-0000-0000-0000-0000000000s1';

const PENDING: Pending[] = [
  {
    id: ID,
    memberId: '00000000-0000-0000-0000-0000000000m1',
    memberName: 'Ada Example',
    weekStart: '2026-12-14',
    submittedAt: '2026-12-18T15:05:00Z',
    totalMinutes: 2400,
    version: 4,
  },
];

function sheet(changes: Partial<Sheet> = {}): Sheet {
  return {
    id: ID,
    memberId: '00000000-0000-0000-0000-0000000000m1',
    memberName: 'Ada Example',
    weekStart: '2026-12-14',
    status: 'submitted',
    submittedAt: '2026-12-18T15:05:00Z',
    decidedAt: null,
    decidedBy: null,
    comment: null,
    canDecide: true,
    totalMinutes: 540,
    version: 4,
    lines: [
      { date: '2026-12-15', projectName: 'Harbour app', minutes: 240, note: 'Review' },
      { date: '2026-12-14', projectName: 'Harbour app', minutes: 300, note: '' },
    ],
    ...changes,
  };
}

describe('ApprovalsPage', () => {
  let fixture: ComponentFixture<ApprovalsPage>;
  let http: HttpTestingController;
  let page: HTMLElement;
  let navigate: { mock: { calls: unknown[][] } };

  async function open(id?: string, answer: Sheet = sheet()): Promise<void> {
    fixture = TestBed.createComponent(ApprovalsPage);
    if (id) {
      fixture.componentRef.setInput('id', id);
    }
    page = fixture.nativeElement as HTMLElement;
    http.expectOne('/api/tenant').flush(SETTINGS);
    http.expectOne('/api/approvals').flush(PENDING);
    await fixture.whenStable();
    if (id) {
      http.expectOne(`/api/timesheets/${id}`).flush(answer);
      await fixture.whenStable();
    }
  }

  function button(text: string): HTMLButtonElement | undefined {
    return [...page.querySelectorAll('button')].find((b) => b.textContent?.trim() === text);
  }

  async function type(text: string): Promise<void> {
    const area = page.querySelector('textarea')!;
    area.value = text;
    area.dispatchEvent(new Event('input'));
    await fixture.whenStable();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  });

  afterEach(() => http.verify());

  it('lists the weeks waiting, with the person, the week and the total', async () => {
    await open();
    const item = page.querySelector('[data-testid=pending]')!;
    expect(item.textContent).toContain('Ada Example');
    expect(item.textContent).toMatch(/14\s–\s20 Dec 2026/);
    expect(item.textContent).toContain('40:00');
    expect(item.getAttribute('href')).toBe(`/approvals/${ID}`);
  });

  it('says so when nothing is waiting', async () => {
    fixture = TestBed.createComponent(ApprovalsPage);
    page = fixture.nativeElement as HTMLElement;
    http.expectOne('/api/tenant').flush(SETTINGS);
    http.expectOne('/api/approvals').flush([]);
    await fixture.whenStable();
    expect(page.querySelector('[data-testid=nothing-pending]')).not.toBeNull();
  });

  it('shows the week by day, and the submit time in the tenant time zone', async () => {
    await open(ID);
    const rows = [...page.querySelectorAll('.lines tbody tr')];
    expect(rows[0].textContent).toContain('Mon 14 Dec');
    expect(rows[1].textContent).toContain('Tue 15 Dec');
    expect(page.querySelector('[data-testid=sheet-total]')?.textContent).toBe('9:00');
    // 15:05 UTC is 16:05 in Budapest (and already 05:05 the next day in the browser).
    expect(page.textContent).toContain('Submitted 18 Dec, 16:05');
  });

  it('approves with the version it read and an optional comment', async () => {
    await open(ID);
    button('Approve')!.click();
    const post = http.expectOne({ method: 'POST', url: `/api/timesheets/${ID}/approve` });
    expect(post.request.body).toEqual({ version: 4, comment: null });
    post.flush({ id: ID, status: 'approved', version: 5, weekStart: '2026-12-14' });
    http.expectOne('/api/approvals').flush([]);
    await fixture.whenStable();
    expect(page.querySelector('[data-testid=message]')?.textContent).toBe('Ada Example: approved.');
    expect(navigate.mock.calls).toContainEqual([['/approvals']]);
  });

  it('does not reject without a reason', async () => {
    await open(ID);
    await type('   ');
    button('Reject')!.click();
    await fixture.whenStable();
    http.expectNone(`/api/timesheets/${ID}/reject`);
    expect(page.querySelector('mat-error')?.textContent).toContain('Write why');
  });

  it('rejects with the reason, trimmed', async () => {
    await open(ID);
    await type('  Tuesday is missing.  ');
    button('Reject')!.click();
    const post = http.expectOne({ method: 'POST', url: `/api/timesheets/${ID}/reject` });
    expect(post.request.body).toEqual({ version: 4, comment: 'Tuesday is missing.' });
  });

  it('shows the week again when someone else decided first', async () => {
    await open(ID);
    button('Approve')!.click();
    http.expectOne(`/api/timesheets/${ID}/approve`).flush(
      {
        type: 'urn:timeledger:problem:stale',
        detail: 'Someone else changed this in the meantime. Load it again and retry.',
      },
      { status: 409, statusText: 'Conflict' },
    );
    http
      .expectOne(`/api/timesheets/${ID}`)
      .flush(sheet({ status: 'approved', decidedBy: 'Bo Example', version: 5 }));
    http.expectOne('/api/approvals').flush([]);
    await fixture.whenStable();

    expect(page.querySelector('[data-testid=message]')?.textContent).toContain('Someone else');
    expect(page.querySelector('[data-testid=status]')?.textContent).toBe('approved');
    expect(button('Approve')).toBeUndefined();
  });

  it('offers no decision where the API says no', async () => {
    await open(ID, sheet({ canDecide: false }));
    expect(button('Approve')).toBeUndefined();
    expect(button('Reject')).toBeUndefined();
    expect(page.textContent).toContain('You cannot decide on this week.');
  });
});
