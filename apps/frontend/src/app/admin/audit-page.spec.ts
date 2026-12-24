// The browser is in Kiritimati (UTC+14), the tenant in Budapest: see calendar.spec.ts.
declare const process: { env: Record<string, string | undefined> };
process.env['TZ'] = 'Pacific/Kiritimati';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { AuditEntry } from './admin-api';
import { AuditPage } from './audit-page';
import { ADA, SETTINGS } from './test-data';

function entry(id: number, changes: Partial<AuditEntry> = {}): AuditEntry {
  return {
    id,
    at: '2026-12-18T15:05:00Z',
    actorId: ADA,
    actorName: 'Ada Admin',
    action: 'member.updated',
    entityType: 'member',
    entityId: ADA,
    details: { role: ['member', 'manager'] },
    ...changes,
  };
}

describe('AuditPage', () => {
  let fixture: ComponentFixture<AuditPage>;
  let http: HttpTestingController;
  let page: HTMLElement;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(AuditPage);
    page = fixture.nativeElement as HTMLElement;
    http.expectOne('/api/tenant').flush(SETTINGS);
  });

  afterEach(() => http.verify());

  function rows(): HTMLElement[] {
    return [...page.querySelectorAll<HTMLElement>('[data-testid=audit-entry]')];
  }

  it('shows when (tenant clock), who, what and the details', async () => {
    const first = http.expectOne((r) => r.url === '/api/audit');
    expect(first.request.params.get('limit')).toBe('50');
    expect(first.request.params.has('before')).toBe(false);
    first.flush({
      items: [
        entry(9),
        entry(8, { actorId: null, actorName: null, action: 'tenant.created', details: {} }),
      ],
      next: null,
    });
    await fixture.whenStable();

    expect(rows()[0].textContent).toContain('18 Dec, 16:05');
    expect(rows()[0].textContent).toContain('member.updated');
    expect(rows()[0].querySelector('.details')?.textContent).toBe('{"role":["member","manager"]}');
    expect(rows()[1].textContent).toContain('the system');
    expect(rows()[1].querySelector('.details')?.textContent).toBe('');
    expect([...page.querySelectorAll('button')].length).toBe(0);
  });

  it('shows details as text, never as markup', async () => {
    http
      .expectOne((r) => r.url === '/api/audit')
      .flush({
        items: [entry(1, { details: { name: ['<img src=x onerror=alert(1)>', 'b'] } })],
        next: null,
      });
    await fixture.whenStable();
    expect(page.querySelector('img')).toBeNull();
    expect(rows()[0].querySelector('.details')?.textContent).toContain('<img src=x');
  });

  it('loads older entries from where the page ended', async () => {
    http.expectOne((r) => r.url === '/api/audit').flush({ items: [entry(9)], next: 9 });
    await fixture.whenStable();
    [...page.querySelectorAll('button')].find((b) => b.textContent?.includes('Older'))!.click();
    const older = http.expectOne((r) => r.url === '/api/audit');
    expect(older.request.params.get('before')).toBe('9');
    older.flush({ items: [entry(8)], next: null });
    await fixture.whenStable();
    expect(rows().length).toBe(2);
  });
});
