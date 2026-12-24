import { HttpClient, HttpParams, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { components } from '../api/schema';

export type Report = components['schemas']['ReportsReport'];
export type ReportRow = components['schemas']['ReportsRow'];

/** The states of a week, in the API's order. */
export const STATES = ['draft', 'submitted', 'approved', 'rejected'] as const;
export type State = (typeof STATES)[number];

export interface ReportQuery {
  from: string;
  to: string;
  groupBy: 'project' | 'member' | 'week';
  /** Empty means every state. */
  states: State[];
}

/** The calls of the reports page. What a caller may see is decided by the API. */
@Injectable({ providedIn: 'root' })
export class ReportsApi {
  private readonly http = inject(HttpClient);

  report(query: ReportQuery): Observable<Report> {
    return this.http.get<Report>('/api/reports', {
      params: params(query).set('groupBy', query.groupBy),
    });
  }

  /** The CSV as a file: through HttpClient, so the token goes with it (a plain link has none). */
  csv(query: ReportQuery): Observable<HttpResponse<Blob>> {
    return this.http.get('/api/reports/entries.csv', {
      params: params(query),
      responseType: 'blob',
      observe: 'response',
    });
  }
}

function params(query: ReportQuery): HttpParams {
  let result = new HttpParams().set('from', query.from).set('to', query.to);
  for (const state of query.states) {
    result = result.append('status', state);
  }
  return result;
}

/** The file name from Content-Disposition, or a safe default. */
export function fileName(disposition: string | null, fallback: string): string {
  const match = /filename="?([^";]+)"?/i.exec(disposition ?? '');
  const name = match?.[1].trim() ?? '';
  // Only a plain name: never a path.
  return /^[\w.-]+$/.test(name) ? name : fallback;
}
