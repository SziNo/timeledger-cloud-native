import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { switchMap, take } from 'rxjs';

/**
 * Puts the access token on requests to this app's own API: the same origin and a path under
 * /api/. Never on any other URL, so the token cannot leak to another site, whatever a component
 * calls.
 */
export const apiTokenInterceptor: HttpInterceptorFn = (request, next) => {
  if (!isOwnApi(request.url, window.location.origin)) {
    return next(request);
  }
  return inject(OidcSecurityService)
    .getAccessToken()
    .pipe(
      take(1),
      switchMap((token) =>
        next(token ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : request),
      ),
    );
};

/** Whether {@code url} goes to this origin's /api/ (relative URLs are this origin). */
export function isOwnApi(url: string, origin: string): boolean {
  let target: URL;
  try {
    target = new URL(url, origin);
  } catch {
    return false;
  }
  return target.origin === origin && target.pathname.startsWith('/api/');
}
