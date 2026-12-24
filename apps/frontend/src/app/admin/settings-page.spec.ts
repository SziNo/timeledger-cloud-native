import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TenantService } from '../tenant.service';
import { SettingsPage, dayName, timeZones } from './settings-page';
import { SETTINGS } from './test-data';

describe('SettingsPage', () => {
  let fixture: ComponentFixture<SettingsPage>;
  let http: HttpTestingController;
  let page: HTMLElement;

  async function open(settings = SETTINGS): Promise<void> {
    fixture = TestBed.createComponent(SettingsPage);
    page = fixture.nativeElement as HTMLElement;
    http.expectOne('/api/tenant').flush(settings);
    await fixture.whenStable();
  }

  function button(text: string): HTMLButtonElement {
    return [...page.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)!;
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('names the days in the interface language, Monday first', () => {
    expect(dayName(1)).toBe('Monday');
    expect(dayName(7)).toBe('Sunday');
  });

  it('offers the IANA time zones, and keeps the current one even if the browser lacks it', () => {
    expect(timeZones('Europe/Budapest')).toContain('America/Los_Angeles');
    expect(timeZones('Etc/Unknown')[0]).toBe('Etc/Unknown');
  });

  it('saves with the version it read, and the app uses the new settings at once', async () => {
    await open();
    const name = page.querySelector<HTMLInputElement>('form input')!;
    name.value = ' Example Group ';
    name.dispatchEvent(new Event('input'));
    button('Save').click();

    const put = http.expectOne({ method: 'PUT', url: '/api/tenant' });
    expect(put.request.body).toEqual({
      name: 'Example Group',
      timeZone: 'Europe/Budapest',
      weekStart: 1,
      roundingMinutes: 15,
      version: 2,
    });
    put.flush({ ...SETTINGS, name: 'Example Group', version: 3 });
    await fixture.whenStable();
    expect(TestBed.inject(TenantService).settings()?.version).toBe(3);
    expect(page.querySelector('[data-testid=message]')?.textContent).toBe(
      'The settings are saved.',
    );
  });

  it('locks the first day of the week once weeks were submitted, and still sends it', async () => {
    await open({ ...SETTINGS, weekStartLocked: true });
    expect(page.querySelector('[data-testid=week-start-locked]')).not.toBeNull();
    const component = fixture.componentInstance as unknown as {
      form: { controls: { weekStart: { disabled: boolean } } };
    };
    expect(component.form.controls.weekStart.disabled).toBe(true);

    button('Save').click();
    expect(http.expectOne('/api/tenant').request.body.weekStart).toBe(1);
  });

  it('reads the settings again when another admin changed them first', async () => {
    await open();
    button('Save').click();
    http
      .expectOne({ method: 'PUT', url: '/api/tenant' })
      .flush(
        { type: 'urn:timeledger:problem:stale', detail: 'Someone else changed this.' },
        { status: 409, statusText: 'Conflict' },
      );
    http.expectOne({ method: 'GET', url: '/api/tenant' }).flush({ ...SETTINGS, version: 9 });
    await fixture.whenStable();
    expect(TestBed.inject(TenantService).settings()?.version).toBe(9);
  });
});
