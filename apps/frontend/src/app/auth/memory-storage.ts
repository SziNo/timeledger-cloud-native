import { Injectable } from '@angular/core';
import { AbstractSecurityStorage } from 'angular-auth-oidc-client';

/**
 * Where the OIDC library keeps its data: the tokens only in memory, never in localStorage or
 * sessionStorage (A0 decision; an XSS reads both).
 *
 * The sign-in leaves the page (to the identity provider and back), so what the answer is checked
 * with must survive that one page load: the state, the nonce, the PKCE code verifier, and the
 * provider's public endpoints (where to trade the code). Only those go to sessionStorage, and only
 * until the tokens arrive; then the entry is removed. Without the code from the same sign-in, the
 * code verifier is worth nothing.
 */
@Injectable()
export class MemoryStorage implements AbstractSecurityStorage {
  /** The values that must survive the redirect to the identity provider and back. */
  static readonly REDIRECT_KEYS = [
    'authStateControl',
    'authNonce',
    'codeVerifier',
    'authWellKnownEndPoints',
  ];
  /** The prefix of the sessionStorage entry during a sign-in. */
  static readonly PREFIX = 'timeledger.signin.';

  private readonly values = new Map<string, string>();

  read(key: string): string | null {
    const inMemory = this.values.get(key);
    if (inMemory !== undefined) {
      return inMemory;
    }
    // After the redirect: the memory is empty, the sign-in's values come back once.
    return sessionStorage.getItem(MemoryStorage.PREFIX + key);
  }

  write(key: string, value: string): void {
    this.values.set(key, value);
    const data = parse(value);
    const signedIn = data !== null && data['authzData'] !== undefined && data['authzData'] !== '';
    const redirect: Record<string, unknown> = {};
    for (const name of MemoryStorage.REDIRECT_KEYS) {
      if (data?.[name] !== undefined && data[name] !== '') {
        redirect[name] = data[name];
      }
    }
    if (signedIn || Object.keys(redirect).length === 0) {
      sessionStorage.removeItem(MemoryStorage.PREFIX + key);
    } else {
      sessionStorage.setItem(MemoryStorage.PREFIX + key, JSON.stringify(redirect));
    }
  }

  remove(key: string): void {
    this.values.delete(key);
    sessionStorage.removeItem(MemoryStorage.PREFIX + key);
  }

  clear(): void {
    for (const key of this.values.keys()) {
      sessionStorage.removeItem(MemoryStorage.PREFIX + key);
    }
    this.values.clear();
  }
}

function parse(value: string): Record<string, unknown> | null {
  try {
    const data: unknown = JSON.parse(value);
    return typeof data === 'object' && data !== null ? (data as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}
