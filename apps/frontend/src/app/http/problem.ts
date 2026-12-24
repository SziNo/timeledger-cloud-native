import { HttpErrorResponse } from '@angular/common/http';

/** The problem the API answered with (RFC 9457), as far as the pages read it. */
export interface Problem {
  type?: string;
  title?: string;
  detail?: string;
  errors?: { field: string; message: string }[];
}

/** The type of a 409 that means "someone changed it since you read it". */
export const STALE = 'urn:timeledger:problem:stale';

/**
 * The sentence to show for a failed call: the API's detail, and the fields' messages ("minutes:
 * must be at most 1440") when it names fields.
 */
export function problemText(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 0) {
      return 'The API could not be reached. Try again later.';
    }
    // The gateway's answer, not the API's: its body is not a problem (see the banner).
    if (error.status === 429) {
      return 'Too many requests right now. Please wait a moment and try again.';
    }
    const problem = (typeof error.error === 'object' && error.error ? error.error : {}) as Problem;
    const fields = (problem.errors ?? []).map((e) => `${e.field}: ${e.message}`);
    const text = problem.detail || problem.title;
    if (text) {
      return fields.length > 0 ? `${text} ${fields.join('; ')}` : text;
    }
  }
  return 'Something went wrong. Try again.';
}

/** Someone changed the row first: the view reloads, and the person tries again. */
export function isStale(error: unknown): boolean {
  return (
    error instanceof HttpErrorResponse &&
    error.status === 409 &&
    (error.error as Problem | null)?.type === STALE
  );
}
