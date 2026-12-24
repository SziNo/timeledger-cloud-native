import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { of } from 'rxjs';
import { apiTokenInterceptor, isOwnApi } from './api-token.interceptor';

describe('apiTokenInterceptor', () => {
  const origin = window.location.origin;
  let http: HttpClient;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([apiTokenInterceptor])),
        provideHttpClientTesting(),
        { provide: OidcSecurityService, useValue: { getAccessToken: () => of('the-token') } },
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function authorizationOf(url: string): string | null {
    http.get(url).subscribe();
    const request = backend.expectOne(url);
    request.flush({});
    return request.request.headers.get('Authorization');
  }

  it('puts the token on the own API, relative or absolute', () => {
    expect(authorizationOf('/api/me')).toBe('Bearer the-token');
    expect(authorizationOf(`${origin}/api/weeks/2026-12-14`)).toBe('Bearer the-token');
  });

  it('never puts the token on another origin', () => {
    for (const url of [
      'https://evil.example.com/api/me',
      '//evil.example.com/api/me',
      'http://localhost:8180/realms/timeledger/protocol/openid-connect/userinfo',
      `${origin.replace('http', 'https')}/api/me`,
    ]) {
      expect(authorizationOf(url)).toBeNull();
    }
  });

  it('never puts the token on the own origin outside /api/', () => {
    for (const url of ['/config.json', '/apix/me', '/api', `${origin}/index.html`]) {
      expect(authorizationOf(url)).toBeNull();
    }
  });
});

describe('isOwnApi', () => {
  const origin = 'https://timeledger.example.com';

  it('accepts only this origin and /api/', () => {
    expect(isOwnApi('/api/me', origin)).toBe(true);
    expect(isOwnApi('api/me', origin)).toBe(true);
    expect(isOwnApi('https://timeledger.example.com/api/me', origin)).toBe(true);
    expect(isOwnApi('https://timeledger.example.com.evil.example.com/api/me', origin)).toBe(false);
    expect(isOwnApi('https://user@evil.example.com/api/me', origin)).toBe(false);
    expect(isOwnApi('http://timeledger.example.com/api/me', origin)).toBe(false);
    expect(isOwnApi('https://timeledger.example.com:8443/api/me', origin)).toBe(false);
  });
});
