import { MemoryStorage } from './memory-storage';

describe('MemoryStorage', () => {
  const key = 'timeledger-web';
  const beforeRedirect = JSON.stringify({
    authStateControl: 'state-1',
    authNonce: 'nonce-1',
    codeVerifier: 'verifier-1',
    authWellKnownEndPoints: { tokenEndpoint: 'https://idp.example.com/token' },
    // Anything else stays in memory only.
    storageCodeFlowInProgress: true,
  });
  const signedIn = JSON.stringify({
    authStateControl: 'state-1',
    authNonce: 'nonce-1',
    codeVerifier: 'verifier-1',
    authzData: 'the-access-token',
    authnResult: { refresh_token: 'the-refresh-token', id_token: 'the-id-token' },
    authWellKnownEndPoints: { tokenEndpoint: 'https://idp.example.com/token' },
  });

  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('keeps only the sign-in values in sessionStorage while the browser is away', () => {
    new MemoryStorage().write(key, beforeRedirect);
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(1);
    const stored = JSON.parse(sessionStorage.getItem(MemoryStorage.PREFIX + key) ?? '{}');
    expect(stored).toEqual({
      authStateControl: 'state-1',
      authNonce: 'nonce-1',
      codeVerifier: 'verifier-1',
      authWellKnownEndPoints: { tokenEndpoint: 'https://idp.example.com/token' },
    });
  });

  it('gives them back after the page came back from the identity provider', () => {
    new MemoryStorage().write(key, beforeRedirect);
    // A new page: a new instance with an empty memory.
    const afterRedirect = new MemoryStorage();
    expect(JSON.parse(afterRedirect.read(key) ?? '{}').codeVerifier).toBe('verifier-1');
  });

  it('keeps the tokens only in memory and leaves both browser storages empty', () => {
    const storage = new MemoryStorage();
    storage.write(key, beforeRedirect);
    storage.write(key, signedIn);
    expect(storage.read(key)).toBe(signedIn);
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
  });

  it('forgets everything on sign-out', () => {
    const storage = new MemoryStorage();
    storage.write(key, signedIn);
    storage.clear();
    expect(storage.read(key)).toBeNull();
    storage.write(key, beforeRedirect);
    storage.remove(key);
    expect(storage.read(key)).toBeNull();
    expect(sessionStorage.length).toBe(0);
  });
});
