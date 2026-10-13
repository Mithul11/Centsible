/**
 * The signed-in session, held in memory only. Tokens are never written to localStorage, sessionStorage,
 * cookies or the console; a page reload signs the user out. (The API returns the refresh token in the JSON
 * body, so there is no httpOnly cookie to rely on.)
 */

interface SessionTokens {
  accessToken: string;
  refreshToken: string;
}

let tokens: SessionTokens | null = null;
let version = 0;
let endedBecauseExpired = false;
const listeners = new Set<() => void>();

function notify(): void {
  version += 1;
  for (const listener of listeners) listener();
}

export const session = {
  accessToken(): string | null {
    return tokens?.accessToken ?? null;
  },
  refreshToken(): string | null {
    return tokens?.refreshToken ?? null;
  },
  isSignedIn(): boolean {
    return tokens !== null;
  },
  set(next: SessionTokens): void {
    tokens = { accessToken: next.accessToken, refreshToken: next.refreshToken };
    endedBecauseExpired = false;
    notify();
  },
  /** `expired` is true when the session ended because the refresh failed, not because the user signed out. */
  clear(expired = false): void {
    if (tokens === null) return;
    tokens = null;
    endedBecauseExpired = expired;
    notify();
  },
  endedBecauseExpired(): boolean {
    return endedBecauseExpired;
  },
  subscribe(listener: () => void): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
  },
  /** Changes whenever the session changes; used with useSyncExternalStore. */
  snapshot(): number {
    return version;
  },
};
