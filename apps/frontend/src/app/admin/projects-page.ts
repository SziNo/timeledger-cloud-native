import { Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { Observable } from 'rxjs';
import { isStale, problemText } from '../http/problem';
import { AdminApi, Assignee, MemberView, Project } from './admin-api';

/**
 * The projects: create, rename, set the lead, archive, and who works on each. An archived project
 * stays in the reports; nobody can log time on it or be added to it (the API's rules).
 */
@Component({
  selector: 'app-projects-page',
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
  ],
  templateUrl: './projects-page.html',
  styleUrl: './admin.scss',
})
export class ProjectsPage {
  private readonly api = inject(AdminApi);

  protected readonly projects = signal<Project[] | null>(null);
  protected readonly members = signal<MemberView[]>([]);
  protected readonly editing = signal<Project | null>(null);
  /** The project whose people are shown, and them. */
  protected readonly open = signal<Project | null>(null);
  protected readonly assignees = signal<Assignee[] | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);

  protected readonly names = computed(
    () => new Map(this.members().map((m) => [m.id, m.displayName])),
  );
  /** Who may lead a project: an active admin or manager. */
  protected readonly leads = computed(() =>
    this.members().filter((m) => m.active && m.role !== 'member'),
  );
  /** Who can still be added to the open project: active, and not on it yet. */
  protected readonly candidates = computed(() => {
    const on = new Set((this.assignees() ?? []).map((a) => a.memberId));
    return this.members().filter((m) => m.active && !on.has(m.id));
  });

  protected readonly create = new FormGroup({
    name: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(200)],
    }),
    leadId: new FormControl<string | null>(null),
  });
  protected readonly form = new FormGroup({
    name: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(200)],
    }),
    leadId: new FormControl<string | null>(null),
    archived: new FormControl(false, { nonNullable: true }),
  });
  protected readonly toAdd = new FormControl<string | null>(null);

  constructor() {
    this.load();
    this.api.members().subscribe({
      next: (members) => this.members.set(members),
      error: (error: unknown) => this.message.set(problemText(error)),
    });
  }

  protected add(): void {
    if (this.create.invalid) {
      this.create.markAllAsTouched();
      return;
    }
    const value = this.create.getRawValue();
    this.run(this.api.addProject({ name: value.name.trim(), leadId: value.leadId }), (p) => {
      this.create.reset();
      this.message.set(`${p.name}: created.`);
    });
  }

  protected edit(project: Project): void {
    this.editing.set(project);
    this.form.reset({ name: project.name, leadId: project.leadId, archived: project.archived });
  }

  protected cancel(): void {
    this.editing.set(null);
  }

  protected save(): void {
    const project = this.editing();
    if (!project || this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    this.run(
      this.api.changeProject(project.id, {
        name: value.name.trim(),
        leadId: value.leadId,
        archived: value.archived,
        version: project.version,
      }),
      (p) => {
        this.editing.set(null);
        this.message.set(`${p.name}: saved.`);
      },
    );
  }

  protected showPeople(project: Project): void {
    if (this.open()?.id === project.id) {
      this.open.set(null);
      return;
    }
    this.open.set(project);
    this.loadAssignees(project.id);
  }

  protected assign(project: Project): void {
    const memberId = this.toAdd.value;
    if (memberId) {
      this.run(this.api.assign(project.id, memberId), () => {
        this.toAdd.reset();
        this.loadAssignees(project.id);
      });
    }
  }

  protected unassign(project: Project, assignee: Assignee): void {
    this.run(this.api.unassign(project.id, assignee.memberId), () =>
      this.loadAssignees(project.id),
    );
  }

  /** One call at a time; afterwards the list is read again. */
  private run<T>(call: Observable<T>, done: (result: T) => void): void {
    this.busy.set(true);
    this.message.set(null);
    call.subscribe({
      next: (result) => {
        this.busy.set(false);
        done(result);
        this.load();
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.message.set(problemText(error));
        if (isStale(error)) {
          this.editing.set(null);
          this.load();
        }
      },
    });
  }

  private load(): void {
    this.api.projects().subscribe({
      next: (projects) => this.projects.set(projects),
      error: (error: unknown) => this.message.set(problemText(error)),
    });
  }

  private loadAssignees(projectId: string): void {
    this.assignees.set(null);
    this.api.assignees(projectId).subscribe({
      next: (assignees) => {
        if (this.open()?.id === projectId) {
          this.assignees.set(assignees);
        }
      },
      error: (error: unknown) => this.message.set(problemText(error)),
    });
  }
}
