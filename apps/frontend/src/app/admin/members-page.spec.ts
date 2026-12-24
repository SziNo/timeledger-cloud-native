import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MeService } from '../me.service';
import { MembersPage } from './members-page';
import { ADA, BO, CY, members } from './test-data';

describe('MembersPage', () => {
  let fixture: ComponentFixture<MembersPage>;
  let http: HttpTestingController;
  let page: HTMLElement;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: MeService, useValue: { me: signal({ id: ADA }) } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(MembersPage);
    page = fixture.nativeElement as HTMLElement;
    http.expectOne('/api/members').flush(members());
    await fixture.whenStable();
  });

  afterEach(() => http.verify());

  function rows(): HTMLElement[] {
    return [...page.querySelectorAll<HTMLElement>('[data-testid=member]')];
  }

  async function edit(index: number): Promise<void> {
    rows()[index].querySelector('button')!.click();
    await fixture.whenStable();
  }

  function button(text: string): HTMLButtonElement {
    return [...page.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)!;
  }

  it('lists everyone with their approver and status, and marks the signed-in admin', () => {
    expect(rows().length).toBe(4);
    expect(rows()[0].textContent).toContain('Ada Admin (you)');
    expect(rows()[2].textContent).toContain('Bo Manager');
    expect(rows()[3].textContent).toContain('deactivated, never signed in');
    expect(rows()[3].classList).toContain('inactive');
  });

  it('offers as approver only active admins and managers, never the member themselves', async () => {
    await edit(1); // Bo
    const component = fixture.componentInstance as unknown as {
      approvers: () => { id: string }[];
    };
    expect(component.approvers().map((m) => m.id)).toEqual([ADA]);
  });

  it('saves with the version it read, and reads the list again', async () => {
    await edit(2); // Cy
    const name = page.querySelector<HTMLInputElement>('form input')!;
    name.value = '  Cy Member-Smith ';
    name.dispatchEvent(new Event('input'));
    button('Save').click();

    const put = http.expectOne(`/api/members/${CY}`);
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({
      displayName: 'Cy Member-Smith',
      role: 'member',
      approverId: BO,
      active: true,
      version: 7,
    });
    put.flush({ ...members()[2], displayName: 'Cy Member-Smith' });
    http.expectOne('/api/members').flush(members());
    await fixture.whenStable();
    expect(page.querySelector('[data-testid=message]')?.textContent).toBe(
      'Cy Member-Smith: saved.',
    );
    expect(page.querySelector('form')).toBeNull();
  });

  it('shows why the API refused, and keeps the form', async () => {
    await edit(0); // Ada, the last admin
    button('Save').click();
    http.expectOne(`/api/members/${ADA}`).flush(
      {
        type: 'urn:timeledger:problem:last-admin',
        detail: 'The tenant must keep at least one active admin.',
        errors: [{ field: 'role', message: 'last admin' }],
      },
      { status: 409, statusText: 'Conflict' },
    );
    await fixture.whenStable();
    expect(page.querySelector('[data-testid=message]')?.textContent).toBe(
      'The tenant must keep at least one active admin. role: last admin',
    );
    expect(page.querySelector('form')).not.toBeNull();
  });

  it('reads the list again when someone else changed the member first', async () => {
    await edit(2);
    button('Save').click();
    http
      .expectOne(`/api/members/${CY}`)
      .flush(
        { type: 'urn:timeledger:problem:stale', detail: 'Someone else changed this.' },
        { status: 409, statusText: 'Conflict' },
      );
    http.expectOne('/api/members').flush(members());
    await fixture.whenStable();
    expect(page.querySelector('form')).toBeNull();
  });
});
