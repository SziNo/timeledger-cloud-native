import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { NOW } from '../clock';
import { problemText } from './problem';
import {
  DEFAULT_WAIT_SECONDS,
  MAX_WAIT_SECONDS,
  RateLimit,
  parseRetryAfter,
  rateLimitInterceptor,
} from './rate-limit';

const START = new Date('2026-12-21T10:00:00Z');

describe('Retry-After', () => {
  it('reads seconds and HTTP dates', () => {
    expect(parseRetryAfter('120', START)).toBe(120);
    expect(parseRetryAfter(' 0 ', START)).toBe(0);
    expect(parseRetryAfter('Mon, 21 Dec 2026 10:00:45 GMT', START)).toBe(45);
    expect(parseRetryAfter('Mon, 21 Dec 2026 09:59:00 GMT', START)).toBe(0);
  });

  it('gives up on what it cannot read', () => {
    expect(parseRetryAfter(null, START)).toBeNull();
    expect(parseRetryAfter('soon', START)).toBeNull();
    expect(parseRetryAfter('-5', START)).toBeNull();
  });
});

describe('the rate limit', () => {
  let now: Date;
  let http: HttpClient;
  let backend: HttpTestingController;
  let rateLimit: RateLimit;

  beforeEach(() => {
    vi.useFakeTimers();
    now = START;
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([rateLimitInterceptor])),
        provideHttpClientTesting(),
        { provide: NOW, useValue: () => now },
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
    rateLimit = TestBed.inject(RateLimit);
  });

  afterEach(() => vi.useRealTimers());

  function tooMany(retryAfter?: string): unknown {
    let failure: unknown;
    http.get('/api/me').subscribe({ error: (error: unknown) => (failure = error) });
    backend.expectOne('/api/me').flush('Too Many Requests', {
      status: 429,
      statusText: 'Too Many Requests',
      headers: retryAfter === undefined ? {} : { 'Retry-After': retryAfter },
    });
    return failure;
  }

  function wait(seconds: number): void {
    now = new Date(now.getTime() + seconds * 1000);
    vi.advanceTimersByTime(seconds * 1000);
  }

  it('counts down the seconds the gateway asked for, then disappears', () => {
    expect(rateLimit.secondsLeft()).toBe(0);
    tooMany('20');
    expect(rateLimit.secondsLeft()).toBe(20);
    wait(5);
    expect(rateLimit.secondsLeft()).toBe(15);
    wait(15);
    expect(rateLimit.secondsLeft()).toBe(0);
    expect(vi.getTimerCount()).toBe(0);
  });

  it('still gives the error to the page, with a kind sentence', () => {
    const failure = tooMany('20');
    expect(problemText(failure)).toBe(
      'Too many requests right now. Please wait a moment and try again.',
    );
  });

  it('waits a default time without a usable header, and never too long', () => {
    tooMany();
    expect(rateLimit.secondsLeft()).toBe(DEFAULT_WAIT_SECONDS);
    tooMany('86400');
    expect(rateLimit.secondsLeft()).toBe(MAX_WAIT_SECONDS);
  });

  it('does not shorten a longer wait', () => {
    tooMany('60');
    tooMany('10');
    expect(rateLimit.secondsLeft()).toBe(60);
  });

  it('leaves other errors alone', () => {
    http.get('/api/me').subscribe({ error: () => undefined });
    backend.expectOne('/api/me').flush(null, { status: 503, statusText: 'Service Unavailable' });
    expect(rateLimit.secondsLeft()).toBe(0);
  });
});
