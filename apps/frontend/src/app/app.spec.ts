import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { of } from 'rxjs';
import { App } from './app';
import { NOW } from './clock';
import { RateLimit } from './http/rate-limit';

describe('App', () => {
  let now = new Date('2026-12-21T10:00:00Z');

  async function render(role: string, fixtureOut?: (f: unknown) => void): Promise<HTMLElement> {
    TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: NOW, useValue: () => now },
        {
          provide: OidcSecurityService,
          useValue: {
            isAuthenticated$: of({ isAuthenticated: true, allConfigsAuthenticated: [] }),
            logoffAndRevokeTokens: () => of(null),
          },
        },
      ],
    });
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/me').flush({
      id: '00000000-0000-0000-0000-000000000001',
      tenantId: '00000000-0000-0000-0000-000000000002',
      tenantName: 'Example Ltd',
      email: 'admin@example.com',
      displayName: 'Ada Admin',
      role,
    });
    await fixture.whenStable();
    fixtureOut?.(fixture);
    return fixture.nativeElement as HTMLElement;
  }

  function menu(page: HTMLElement): string[] {
    return Array.from(page.querySelectorAll('mat-nav-list a')).map(
      (a) => a.textContent?.trim() ?? '',
    );
  }

  it('shows the user and their tenant', async () => {
    const page = await render('admin');
    expect(page.querySelector('[data-testid="signed-in"]')?.textContent).toContain('Ada Admin');
    expect(page.querySelector('[data-testid="signed-in"]')?.textContent).toContain('Example Ltd');
  });

  it('shows each role its menu', async () => {
    expect(menu(await render('member'))).toEqual(['My week', 'Reports']);
    TestBed.resetTestingModule();
    expect(menu(await render('manager'))).toEqual(['My week', 'Approvals', 'Reports']);
    TestBed.resetTestingModule();
    expect(menu(await render('admin'))).toEqual([
      'My week',
      'Approvals',
      'Reports',
      'Administration',
    ]);
  });

  it('tells the user how long to wait after a 429', async () => {
    // Only the countdown's timer: Angular's own scheduling keeps the real ones.
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    try {
      let fixture: { whenStable(): Promise<unknown> } | undefined;
      const page = await render('member', (f) => (fixture = f as typeof fixture));
      expect(page.querySelector('[data-testid=rate-limit]')).toBeNull();

      TestBed.inject(RateLimit).limited(20);
      await fixture!.whenStable();
      expect(page.querySelector('[data-testid=rate-limit]')?.textContent).toContain(
        'wait 20 seconds',
      );

      now = new Date(now.getTime() + 20_000);
      vi.advanceTimersByTime(20_000);
      await fixture!.whenStable();
      expect(page.querySelector('[data-testid=rate-limit]')).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });
});
