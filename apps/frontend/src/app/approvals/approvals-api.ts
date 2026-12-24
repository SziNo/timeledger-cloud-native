import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { components } from '../api/schema';

type Schemas = components['schemas'];
export type Pending = Schemas['TimesheetsPending'];
export type Sheet = Schemas['TimesheetsSheet'];
export type SheetState = Schemas['TimesheetsState'];

/** The calls of the approvals page. */
@Injectable({ providedIn: 'root' })
export class ApprovalsApi {
  private readonly http = inject(HttpClient);

  pending(): Observable<Pending[]> {
    return this.http.get<Pending[]>('/api/approvals');
  }

  sheet(id: string): Observable<Sheet> {
    return this.http.get<Sheet>(`/api/timesheets/${id}`);
  }

  approve(sheet: Sheet, comment: string): Observable<SheetState> {
    const text = comment.trim();
    return this.http.post<SheetState>(`/api/timesheets/${sheet.id}/approve`, {
      version: sheet.version,
      comment: text === '' ? null : text,
    });
  }

  reject(sheet: Sheet, comment: string): Observable<SheetState> {
    return this.http.post<SheetState>(`/api/timesheets/${sheet.id}/reject`, {
      version: sheet.version,
      comment: comment.trim(),
    });
  }
}
