import { Component, effect, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatListModule } from '@angular/material/list';
import { MatSidenavModule } from '@angular/material/sidenav';
import { MatToolbarModule } from '@angular/material/toolbar';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { RateLimit } from './http/rate-limit';
import { MeService } from './me.service';

/** The frame: a toolbar with the user, a menu by role, and the page. */
@Component({
  selector: 'app-root',
  imports: [
    RouterOutlet,
    RouterLink,
    RouterLinkActive,
    MatToolbarModule,
    MatSidenavModule,
    MatListModule,
    MatButtonModule,
  ],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {
  private readonly oidc = inject(OidcSecurityService);
  protected readonly rateLimit = inject(RateLimit);
  protected readonly meService = inject(MeService);
  protected readonly signedIn = toSignal(this.oidc.isAuthenticated$, {
    initialValue: { isAuthenticated: false, allConfigsAuthenticated: [] },
  });

  constructor() {
    // The sign-in itself is checked at start (app.config.ts); here: who is it?
    effect(() => {
      if (this.signedIn().isAuthenticated) {
        this.meService.load();
      }
    });
  }

  /** Signs out at the identity provider and revokes the refresh token. */
  signOut(): void {
    this.oidc.logoffAndRevokeTokens().subscribe();
  }
}
