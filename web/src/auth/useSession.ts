import { useSyncExternalStore } from 'react';
import { session } from '../api/session';

/** Re-renders when the in-memory session changes. Returns whether a user is signed in. */
export function useSignedIn(): boolean {
  useSyncExternalStore(session.subscribe, session.snapshot, session.snapshot);
  return session.isSignedIn();
}
