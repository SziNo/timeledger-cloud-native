import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { components } from '../api/schema';

type Schemas = components['schemas'];
export type Week = Schemas['WeeksWeek'];
export type Entry = Schemas['WeeksEntry'];
export type NewEntry = Schemas['WeeksControllerNewEntry'];
export type ChangedEntry = Schemas['WeeksControllerChangedEntry'];
export type Copied = Schemas['WeeksCopied'];
export type SheetState = Schemas['TimesheetsState'];

/** The calls of the week view. The token is added by the interceptor. */
@Injectable({ providedIn: 'root' })
export class WeekApi {
  private readonly http = inject(HttpClient);

  week(weekStart: string): Observable<Week> {
    return this.http.get<Week>(`/api/weeks/${weekStart}`);
  }

  add(entry: NewEntry): Observable<Entry> {
    return this.http.post<Entry>('/api/entries', entry);
  }

  change(id: string, entry: ChangedEntry): Observable<Entry> {
    return this.http.put<Entry>(`/api/entries/${id}`, entry);
  }

  remove(entry: Entry): Observable<void> {
    return this.http.delete<void>(`/api/entries/${entry.id}`, {
      params: { version: entry.version },
    });
  }

  copyPrevious(weekStart: string): Observable<Copied> {
    return this.http.post<Copied>(`/api/weeks/${weekStart}/copy-previous`, null);
  }

  submit(weekStart: string): Observable<SheetState> {
    return this.http.post<SheetState>(`/api/weeks/${weekStart}/submit`, null);
  }

  withdraw(weekStart: string): Observable<SheetState> {
    return this.http.post<SheetState>(`/api/weeks/${weekStart}/withdraw`, null);
  }
}
