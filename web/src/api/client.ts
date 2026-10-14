import { ApiError, networkError, problemFromBody } from '../lib/problem';
import { session } from './session';
import type { TokenResponse } from './types';

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE';
  /** JSON-serialised unless it is FormData. */
  body?: unknown;
  query?: Record<string, string | number | undefined | null>;
  idempotencyKey?: string;
  /** Public endpoints (signup/login/refresh) send no bearer token and never trigger a refresh. */
  auth?: boolean;
  signal?: AbortSignal;
  /** Overrides the Accept header (the chat stream asks for text/event-stream). */
  accept?: string;
}

export interface ApiResponse<T> {
  data: T;
  status: number;
  /** True when the server replayed an earlier result for the same Idempotency-Key. */
  replayed: boolean;
}

let refreshing: Promise<boolean> | null = null;

/** Exchanges the refresh token once; concurrent 401s share the same attempt. Rotated tokens replace the old. */
async function refreshSession(): Promise<boolean> {
  const refreshToken = session.refreshToken();
  if (!refreshToken) return false;
  refreshing ??= (async () => {
    try {
      const res = await fetch('/api/auth/refresh', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
        body: JSON.stringify({ refreshToken }),
        credentials: 'same-origin',
      });
      if (!res.ok) return false;
      const tokens = (await res.json()) as TokenResponse;
      session.set({ accessToken: tokens.accessToken, refreshToken: tokens.refreshToken });
      return true;
    } catch {
      return false;
    } finally {
      refreshing = null;
    }
  })();
  return refreshing;
}

function buildUrl(path: string, query?: RequestOptions['query']): string {
  if (!query) return path;
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) {
    if (value !== undefined && value !== null && value !== '') params.set(key, String(value));
  }
  const qs = params.toString();
  return qs ? `${path}?${qs}` : path;
}

async function send(path: string, options: RequestOptions): Promise<Response> {
  const headers: Record<string, string> = { Accept: options.accept ?? 'application/json, application/problem+json' };
  let body: BodyInit | undefined;
  if (options.body instanceof FormData) {
    body = options.body;
  } else if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(options.body);
  }
  if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;
  const token = options.auth === false ? null : session.accessToken();
  if (token) headers['Authorization'] = `Bearer ${token}`;
  try {
    return await fetch(buildUrl(path, options.query), {
      method: options.method ?? 'GET',
      headers,
      body,
      credentials: 'same-origin',
      signal: options.signal,
    });
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') throw e;
    throw networkError();
  }
}

/**
 * Sends a request. On a 401 from an authenticated call it tries one refresh and retries once; if that fails the
 * in-memory session is cleared, which sends the user to the login screen.
 */
async function sendWithRefresh(path: string, options: RequestOptions): Promise<Response> {
  let res = await send(path, options);
  if (res.status === 401 && options.auth !== false && session.isSignedIn()) {
    const refreshed = await refreshSession();
    if (refreshed) {
      res = await send(path, options);
    }
    if (!refreshed || res.status === 401) {
      session.clear(true);
    }
  }
  return res;
}

/** Calls the API (see sendWithRefresh for 401 handling). Errors are thrown as ApiError. */
export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<ApiResponse<T>> {
  const res = await sendWithRefresh(path, options);
  if (!res.ok) {
    throw problemFromBody(res.status, await res.text().catch(() => ''), res.headers.get('Retry-After'));
  }
  const text = res.status === 204 ? '' : await res.text();
  return {
    data: (text ? JSON.parse(text) : undefined) as T,
    status: res.status,
    replayed: res.headers.get('Idempotent-Replayed') === 'true',
  };
}

/**
 * Like apiRequest, but returns the successful Response unread so the caller can consume a streamed body
 * (Server-Sent Events). Errors before streaming are thrown as ApiError, with Retry-After on a 429.
 */
export async function apiStream(path: string, options: RequestOptions = {}): Promise<Response> {
  const res = await sendWithRefresh(path, options);
  if (!res.ok) {
    throw problemFromBody(res.status, await res.text().catch(() => ''), res.headers.get('Retry-After'));
  }
  return res;
}

export async function api<T>(path: string, options: RequestOptions = {}): Promise<T> {
  return (await apiRequest<T>(path, options)).data;
}

export { ApiError };
