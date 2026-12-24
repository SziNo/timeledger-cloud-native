import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { tap } from 'rxjs';
import { NOW } from '../clock';

/** How long to wait when the gateway gives no usable Retry-After. */
export const DEFAULT_WAIT_SECONDS = 30;
/** A Retry-After longer than this is shown as this: a page that says "wait 3 hours" helps nobody. */
export const MAX_WAIT_SECONDS = 600;

/**
 * Seconds from a Retry-After header: either seconds ("120") or an HTTP date. Null if missing or
 * unreadable.
 */
export function parseRetryAfter(header: string | null, now: Date): number | null {
  if (header === null) {
    return null;
  }
  const value = header.trim();
  if (/^\d+$/.test(value)) {
    return Number(value);
  }
  // An HTTP date always has month and day names: "-5" or "2026" would parse as years.
  const date = /[a-z]{3}/i.test(value) ? Date.parse(value) : Number.NaN;
  if (Number.isNaN(date)) {
    return null;
  }
  return Math.max(0, Math.ceil((date - now.getTime()) / 1000));
}

/**
 * The tenant's rate limit at the gateway (not the API's): after a 429 the frame shows how long
 * to wait. Nothing is retried by itself: a retry would only add to the load that caused the 429.
 */
@Injectable({ providedIn: 'root' })
export class RateLimit {
  private readonly now = inject(NOW);
  private readonly until = signal<number | null>(null);
  private readonly tick = signal(0);
  private timer: ReturnType<typeof setInterval> | null = null;

  /** Whole seconds left to wait; 0 when there is no limit. */
  readonly secondsLeft = computed(() => {
    this.tick();
    const until = this.until();
    return until === null ? 0 : Math.max(0, Math.ceil((until - this.now().getTime()) / 1000));
  });

  /** A 429 arrived: wait at least {@code seconds} (a later limit never shortens an earlier one). */
  limited(seconds: number | null): void {
    const wait = Math.min(seconds ?? DEFAULT_WAIT_SECONDS, MAX_WAIT_SECONDS);
    const until = this.now().getTime() + wait * 1000;
    this.until.update((current) => (current !== null && current > until ? current : until));
    this.timer ??= setInterval(() => {
      this.tick.update((n) => n + 1);
      if (this.secondsLeft() === 0) {
        this.stop();
      }
    }, 1000);
  }

  private stop(): void {
    if (this.timer !== null) {
      clearInterval(this.timer);
      this.timer = null;
    }
    this.until.set(null);
  }
}

/** Every 429 starts the wait; the error still goes to the caller, who shows its own message. */
export const rateLimitInterceptor: HttpInterceptorFn = (request, next) => {
  const rateLimit = inject(RateLimit);
  const now = inject(NOW);
  return next(request).pipe(
    tap({
      error: (error: unknown) => {
        if (error instanceof HttpErrorResponse && error.status === 429) {
          rateLimit.limited(parseRetryAfter(error.headers.get('Retry-After'), now()));
        }
      },
    }),
  );
};
