import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../lib/problem';
import { apiRequest } from './client';
import { session } from './session';

type Handler = (url: string, init: RequestInit) => Response;

function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  });
}

function authHeader(init: RequestInit): string | undefined {
  return (init.headers as Record<string, string>)['Authorization'];
}

let calls: { url: string; init: RequestInit }[] = [];

function stubFetch(handler: Handler) {
  calls = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit) => {
      calls.push({ url, init });
      return handler(url, init);
    }),
  );
}

describe('apiRequest', () => {
  beforeEach(() => {
    session.set({ accessToken: 'access-1', refreshToken: 'refresh-1' });
  });
  afterEach(() => {
    session.clear();
    vi.unstubAllGlobals();
  });

  it('sends the bearer token and Idempotency-Key and reports replays', async () => {
    stubFetch(() => json(201, { id: 'a' }, { 'Idempotent-Replayed': 'true' }));
    const res = await apiRequest<{ id: string }>('/api/accounts', { method: 'POST', body: { name: 'x' }, idempotencyKey: 'k-1' });
    expect(res.data).toEqual({ id: 'a' });
    expect(res.replayed).toBe(true);
    const headers = calls[0]?.init.headers as Record<string, string>;
    expect(headers['Authorization']).toBe('Bearer access-1');
    expect(headers['Idempotency-Key']).toBe('k-1');
  });

  it('refreshes once on 401, rotates tokens and retries', async () => {
    stubFetch((url, init) => {
      if (url === '/api/auth/refresh') {
        expect(JSON.parse(init.body as string)).toEqual({ refreshToken: 'refresh-1' });
        return json(200, { accessToken: 'access-2', tokenType: 'Bearer', expiresIn: 900, refreshToken: 'refresh-2' });
      }
      return authHeader(init) === 'Bearer access-2' ? json(200, [1]) : json(401, { title: 'Unauthorized' });
    });
    const res = await apiRequest<number[]>('/api/accounts');
    expect(res.data).toEqual([1]);
    expect(calls.map((c) => c.url)).toEqual(['/api/accounts', '/api/auth/refresh', '/api/accounts']);
    expect(session.accessToken()).toBe('access-2');
    expect(session.refreshToken()).toBe('refresh-2');
  });

  it('shares one refresh between concurrent 401s', async () => {
    stubFetch((url, init) => {
      if (url === '/api/auth/refresh') {
        return json(200, { accessToken: 'access-2', tokenType: 'Bearer', expiresIn: 900, refreshToken: 'refresh-2' });
      }
      return authHeader(init) === 'Bearer access-2' ? json(200, {}) : json(401, {});
    });
    await Promise.all([apiRequest('/api/a'), apiRequest('/api/b'), apiRequest('/api/c')]);
    expect(calls.filter((c) => c.url === '/api/auth/refresh')).toHaveLength(1);
  });

  it('signs out when the refresh fails', async () => {
    stubFetch((url) => (url === '/api/auth/refresh' ? json(401, { title: 'Unauthorized' }) : json(401, { title: 'Unauthorized', detail: 'Authentication is required.' })));
    await expect(apiRequest('/api/accounts')).rejects.toBeInstanceOf(ApiError);
    expect(session.isSignedIn()).toBe(false);
    expect(session.endedBecauseExpired()).toBe(true);
  });

  it('does not refresh for public endpoints', async () => {
    stubFetch(() => json(401, { title: 'Unauthorized', detail: 'Invalid email or password.' }));
    await expect(apiRequest('/api/auth/login', { method: 'POST', body: {}, auth: false })).rejects.toMatchObject({
      status: 401,
      detail: 'Invalid email or password.',
    });
    expect(calls).toHaveLength(1);
    expect(authHeader(calls[0]!.init)).toBeUndefined();
    expect(session.isSignedIn()).toBe(true);
  });

  it('throws problem details for errors', async () => {
    stubFetch(() => json(409, { title: 'Conflict', status: 409, detail: 'The resource was changed by another request.' }));
    await expect(apiRequest('/api/transactions/x/details', { method: 'PUT', body: {} })).rejects.toMatchObject({
      status: 409,
      title: 'Conflict',
    });
  });

  it('handles 204 No Content', async () => {
    stubFetch(() => new Response(null, { status: 204 }));
    const res = await apiRequest<void>('/api/tokens/x', { method: 'DELETE' });
    expect(res.status).toBe(204);
    expect(res.data).toBeUndefined();
  });

  it('maps network failures to a readable error', async () => {
    vi.stubGlobal('fetch', vi.fn(() => Promise.reject(new TypeError('fetch failed'))));
    await expect(apiRequest('/api/accounts')).rejects.toMatchObject({ status: 0, title: 'Cannot reach the server' });
  });
});
