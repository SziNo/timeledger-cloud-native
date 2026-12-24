import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { components } from './api/schema';

export type Me = components['schemas']['MeControllerMe'];

/** The signed-in member, as the API knows them (the role comes from the database, not the token). */
@Injectable({ providedIn: 'root' })
export class MeService {
  private readonly http = inject(HttpClient);
  private readonly current = signal<Me | null>(null);
  private readonly failed = signal(false);

  readonly me = this.current.asReadonly();
  readonly error = this.failed.asReadonly();
  readonly canApprove = computed(() => ['admin', 'manager'].includes(this.current()?.role ?? ''));
  readonly isAdmin = computed(() => this.current()?.role === 'admin');

  load(): void {
    this.http.get<Me>('/api/me').subscribe({
      next: (me) => {
        this.current.set(me);
        this.failed.set(false);
      },
      error: () => this.failed.set(true),
    });
  }
}
