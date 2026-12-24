import { HttpClient } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { components } from './api/schema';

export type TenantSettings = components['schemas']['TenantSettingsView'];

/** The tenant's settings: every member may read them, and the week view needs them. */
@Injectable({ providedIn: 'root' })
export class TenantService {
  private readonly http = inject(HttpClient);
  private readonly current = signal<TenantSettings | null>(null);

  readonly settings = this.current.asReadonly();

  /** After an admin saved them: the week view and the reports use the new ones at once. */
  set(settings: TenantSettings): void {
    this.current.set(settings);
  }

  load(): void {
    this.http
      .get<TenantSettings>('/api/tenant')
      .subscribe((settings) => this.current.set(settings));
  }
}
