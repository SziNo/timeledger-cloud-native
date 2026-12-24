import { HttpClient } from '@angular/common/http';
import { inject } from '@angular/core';
import { LogLevel, OpenIdConfiguration, StsConfigHttpLoader } from 'angular-auth-oidc-client';
import { map } from 'rxjs';

/** The settings that differ per environment, read from /config.json at start. */
export interface RuntimeConfig {
  /** The identity provider's issuer URL. */
  authority: string;
  /** The OIDC client id of this app. */
  clientId: string;
}

/**
 * The OIDC settings (A0 decisions): code flow with PKCE, a short access token renewed with a
 * rotating refresh token, everything in memory. The issuer and the client come from
 * /config.json, so the same build runs in every environment.
 */
export function authConfig(config: RuntimeConfig, origin: string): OpenIdConfiguration {
  return {
    authority: config.authority,
    clientId: config.clientId,
    redirectUrl: origin,
    postLogoutRedirectUri: origin,
    responseType: 'code',
    scope: 'openid profile email',
    useRefreshToken: true,
    silentRenew: true,
    renewTimeBeforeTokenExpiresInSeconds: 30,
    ignoreNonceAfterRefresh: true,
    // Keycloak and Cognito give a refresh token to this client without the offline_access scope.
    disableRefreshTokenOfflineAccessScopeWarning: true,
    triggerAuthorizationResultEvent: true,
    logLevel: LogLevel.Warn,
  };
}

export function authConfigLoader(): StsConfigHttpLoader {
  const http = inject(HttpClient);
  return new StsConfigHttpLoader(
    http
      .get<RuntimeConfig>('/config.json')
      .pipe(map((config) => authConfig(config, window.location.origin))),
  );
}
