import { provideHttpClient, withInterceptors } from '@angular/common/http';
import {
  ApplicationConfig,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
} from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import {
  AbstractSecurityStorage,
  OidcSecurityService,
  StsConfigLoader,
  provideAuth,
} from 'angular-auth-oidc-client';
import { firstValueFrom } from 'rxjs';
import { routes } from './app.routes';
import { apiTokenInterceptor } from './auth/api-token.interceptor';
import { authConfigLoader } from './auth/auth.config';
import { MemoryStorage } from './auth/memory-storage';
import { rateLimitInterceptor } from './http/rate-limit';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(routes, withComponentInputBinding()),
    provideHttpClient(withInterceptors([apiTokenInterceptor, rateLimitInterceptor])),
    provideAuth({ loader: { provide: StsConfigLoader, useFactory: authConfigLoader } }),
    { provide: AbstractSecurityStorage, useClass: MemoryStorage },
    // The identity provider's answer (the code in the URL) is handled before the first navigation:
    // otherwise the route guard sees nobody signed in and sends the browser back to sign in again,
    // in a loop.
    provideAppInitializer(() => firstValueFrom(inject(OidcSecurityService).checkAuth())),
  ],
};
