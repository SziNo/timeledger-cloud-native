import { Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { isStale, problemText } from '../http/problem';
import { MeService } from '../me.service';
import { AdminApi, MemberView, ROLES } from './admin-api';

/**
 * The tenant's members: name, role, approver, active. New members come from the add-member command
 * (and their first sign-in links the account). The rules (the last admin, who may approve) are
 * the API's; a refusal is shown with its reason.
 */
@Component({
  selector: 'app-members-page',
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
  ],
  templateUrl: './members-page.html',
  styleUrl: './admin.scss',
})
export class MembersPage {
  private readonly api = inject(AdminApi);
  private readonly me = inject(MeService);

  protected readonly roles = ROLES;
  protected readonly members = signal<MemberView[] | null>(null);
  protected readonly editing = signal<MemberView | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly busy = signal(false);

  protected readonly names = computed(
    () => new Map((this.members() ?? []).map((m) => [m.id, m.displayName])),
  );
  /** Who may approve the member being edited: an active admin or manager, not themselves. */
  protected readonly approvers = computed(() =>
    (this.members() ?? []).filter(
      (m) => m.active && m.role !== 'member' && m.id !== this.editing()?.id,
    ),
  );

  protected readonly form = new FormGroup({
    displayName: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(200)],
    }),
    role: new FormControl('member', { nonNullable: true }),
    approverId: new FormControl<string | null>(null),
    active: new FormControl(true, { nonNullable: true }),
  });

  constructor() {
    this.load();
  }

  protected isMe(member: MemberView): boolean {
    return member.id === this.me.me()?.id;
  }

  protected edit(member: MemberView): void {
    this.editing.set(member);
    this.form.reset({
      displayName: member.displayName,
      role: member.role,
      approverId: member.approverId,
      active: member.active,
    });
  }

  protected cancel(): void {
    this.editing.set(null);
  }

  protected save(): void {
    const member = this.editing();
    if (!member || this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    this.busy.set(true);
    this.message.set(null);
    this.api
      .changeMember(member.id, {
        displayName: value.displayName.trim(),
        role: value.role,
        approverId: value.approverId,
        active: value.active,
        version: member.version,
      })
      .subscribe({
        next: (saved) => {
          this.busy.set(false);
          this.editing.set(null);
          this.message.set(`${saved.displayName}: saved.`);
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
    this.api.members().subscribe({
      next: (members) => this.members.set(members),
      error: (error: unknown) => this.message.set(problemText(error)),
    });
  }
}
