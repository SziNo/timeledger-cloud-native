import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Assignee } from './admin-api';
import { ProjectsPage } from './projects-page';
import { ADA, BO, CY, PROJECT, members } from './test-data';

describe('ProjectsPage', () => {
  let fixture: ComponentFixture<ProjectsPage>;
  let http: HttpTestingController;
  let page: HTMLElement;
  let component: {
    leads: () => { id: string }[];
    candidates: () => { id: string }[];
    toAdd: { setValue(v: string): void };
  };

  async function open(project = PROJECT): Promise<void> {
    fixture = TestBed.createComponent(ProjectsPage);
    component = fixture.componentInstance as unknown as typeof component;
    page = fixture.nativeElement as HTMLElement;
    http.expectOne('/api/projects').flush([project]);
    http.expectOne('/api/members').flush(members());
    await fixture.whenStable();
  }

  function button(text: string): HTMLButtonElement {
    return [...page.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)!;
  }

  async function people(assignees: Assignee[], project = PROJECT): Promise<void> {
    button('People').click();
    http.expectOne(`/api/projects/${project.id}/members`).flush(assignees);
    await fixture.whenStable();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists the projects with their lead', async () => {
    await open();
    const row = page.querySelector('[data-testid=project]')!;
    expect(row.textContent).toContain('Harbour app');
    expect(row.textContent).toContain('Bo Manager');
    expect(row.textContent).toContain('open');
  });

  it('offers as lead only active admins and managers', async () => {
    await open();
    expect(component.leads().map((m) => m.id)).toEqual([ADA, BO]);
  });

  it('creates a project with the name trimmed', async () => {
    await open();
    const name = page.querySelector<HTMLInputElement>('form[aria-label="New project"] input')!;
    name.value = '  Data warehouse ';
    name.dispatchEvent(new Event('input'));
    button('Create').click();
    const post = http.expectOne({ method: 'POST', url: '/api/projects' });
    expect(post.request.body).toEqual({ name: 'Data warehouse', leadId: null });
    post.flush({ ...PROJECT, id: 'p2', name: 'Data warehouse' });
    http.expectOne('/api/projects').flush([PROJECT]);
    await fixture.whenStable();
    expect(page.querySelector('[data-testid=message]')?.textContent).toBe(
      'Data warehouse: created.',
    );
  });

  it('saves a change with the version it read', async () => {
    await open();
    button('Edit').click();
    await fixture.whenStable();
    const archived = page.querySelector<HTMLInputElement>(
      'form[aria-label="Project"] mat-checkbox input',
    )!;
    archived.click();
    await fixture.whenStable();
    button('Save').click();
    const put = http.expectOne(`/api/projects/${PROJECT.id}`);
    expect(put.request.body).toEqual({
      name: 'Harbour app',
      leadId: BO,
      archived: true,
      version: 3,
    });
  });

  it('shows who works on it, and offers only active people not on it yet', async () => {
    await open();
    await people([{ memberId: CY, displayName: 'Cy Member', active: true }]);
    expect(page.querySelectorAll('[data-testid=assignee]').length).toBe(1);
    expect(component.candidates().map((m) => m.id)).toEqual([ADA, BO]);
  });

  it('adds a person, then reads who works on it again', async () => {
    await open();
    await people([{ memberId: CY, displayName: 'Cy Member', active: true }]);

    component.toAdd.setValue(BO);
    button('Add').click();
    const put = http.expectOne(`/api/projects/${PROJECT.id}/members/${BO}`);
    expect(put.request.method).toBe('PUT');
    put.flush(null);
    http.expectOne(`/api/projects/${PROJECT.id}/members`).flush([]);
    http.expectOne('/api/projects').flush([PROJECT]);
    await fixture.whenStable();
  });

  it('removes a person', async () => {
    await open();
    await people([{ memberId: CY, displayName: 'Cy Member', active: true }]);
    button('Remove').click();
    const del = http.expectOne(`/api/projects/${PROJECT.id}/members/${CY}`);
    expect(del.request.method).toBe('DELETE');
  });

  it('adds nobody to an archived project', async () => {
    const archived = { ...PROJECT, archived: true };
    await open(archived);
    await people([], archived);
    expect(page.textContent).toContain('Nobody works on this project yet.');
    expect([...page.querySelectorAll('button')].some((b) => b.textContent?.trim() === 'Add')).toBe(
      false,
    );
  });
});
