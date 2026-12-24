import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { components } from '../api/schema';
import { TenantSettings } from '../tenant.service';

type Schemas = components['schemas'];
export type MemberView = Schemas['MembersView'];
export type MemberChange = Schemas['MembersControllerBody'];
export type Project = Schemas['ProjectsView'];
export type NewProject = Schemas['ProjectsControllerNewProject'];
export type ProjectChange = Schemas['ProjectsControllerBody'];
export type Assignee = Schemas['ProjectsAssignee'];
export type SettingsChange = Schemas['SettingsControllerBody'];
export type AuditPage = Schemas['AuditControllerPage'];
export type AuditEntry = Schemas['AuditControllerEntry'];

/** The roles, as the API names them. */
export const ROLES = ['member', 'manager', 'admin'] as const;
/** The rounding units the API accepts, in minutes. */
export const ROUNDINGS = [1, 5, 6, 10, 15, 30] as const;

/** The calls of the admin pages. Every one of them is for admins only: the API answers 403 else. */
@Injectable({ providedIn: 'root' })
export class AdminApi {
  private readonly http = inject(HttpClient);

  members(): Observable<MemberView[]> {
    return this.http.get<MemberView[]>('/api/members');
  }

  changeMember(id: string, change: MemberChange): Observable<MemberView> {
    return this.http.put<MemberView>(`/api/members/${id}`, change);
  }

  projects(): Observable<Project[]> {
    return this.http.get<Project[]>('/api/projects');
  }

  addProject(project: NewProject): Observable<Project> {
    return this.http.post<Project>('/api/projects', project);
  }

  changeProject(id: string, change: ProjectChange): Observable<Project> {
    return this.http.put<Project>(`/api/projects/${id}`, change);
  }

  assignees(projectId: string): Observable<Assignee[]> {
    return this.http.get<Assignee[]>(`/api/projects/${projectId}/members`);
  }

  assign(projectId: string, memberId: string): Observable<void> {
    return this.http.put<void>(`/api/projects/${projectId}/members/${memberId}`, null);
  }

  unassign(projectId: string, memberId: string): Observable<void> {
    return this.http.delete<void>(`/api/projects/${projectId}/members/${memberId}`);
  }

  changeSettings(change: SettingsChange): Observable<TenantSettings> {
    return this.http.put<TenantSettings>('/api/tenant', change);
  }

  audit(before: number | null): Observable<AuditPage> {
    const params: Record<string, string> = { limit: '50' };
    if (before !== null) {
      params['before'] = String(before);
    }
    return this.http.get<AuditPage>('/api/audit', { params });
  }
}
