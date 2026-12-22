import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  ApiError,
  TOKEN_STORAGE_KEY,
  apiRequest,
  getStoredToken,
  newIdempotencyKey,
  setStoredToken,
  setUnauthorizedHandler,
} from './client';

interface FakeResponse {
  ok: boolean;
  status: number;
  text: () => Promise<string>;
}

function fakeResponse(status: number, body?: unknown): FakeResponse {
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => (body === undefined ? '' : JSON.stringify(body)),
  };
}

function stubFetch(status: number, body?: unknown) {
  const fetchMock = vi.fn().mockResolvedValue(fakeResponse(status, body));
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

afterEach(() => {
  vi.unstubAllGlobals();
  setUnauthorizedHandler(null);
  localStorage.clear();
});

describe('token storage', () => {
  it('stores, reads and clears the token', () => {
    expect(getStoredToken()).toBeNull();
    setStoredToken('jwt-abc');
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBe('jwt-abc');
    expect(getStoredToken()).toBe('jwt-abc');
    setStoredToken(null);
    expect(getStoredToken()).toBeNull();
  });
});

describe('apiRequest', () => {
  it('sends the bearer token, JSON body and idempotency key', async () => {
    setStoredToken('jwt-123');
    const fetchMock = stubFetch(200, { id: 7, name: 'Goa Trip' });

    const result = await apiRequest<{ id: number; name: string }>('/api/groups', {
      method: 'POST',
      body: { name: 'Goa Trip', currency: 'INR' },
      idempotencyKey: 'key-001',
    });

    expect(result).toEqual({ id: 7, name: 'Goa Trip' });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toMatch(/\/api\/groups$/);
    expect(init.method).toBe('POST');
    expect(init.body).toBe(JSON.stringify({ name: 'Goa Trip', currency: 'INR' }));
    const headers = init.headers as Record<string, string>;
    expect(headers.Authorization).toBe('Bearer jwt-123');
    expect(headers['Idempotency-Key']).toBe('key-001');
    expect(headers['Content-Type']).toBe('application/json');
    expect(headers.Accept).toBe('application/json');
  });

  it('does not send Authorization or idempotency headers for anonymous requests', async () => {
    setStoredToken('jwt-123');
    const fetchMock = stubFetch(200, { accessToken: 'x' });

    await apiRequest('/api/auth/login', {
      method: 'POST',
      body: { email: 'a@b.com', password: 'secret' },
      anonymous: true,
    });

    const [, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    const headers = init.headers as Record<string, string>;
    expect(headers.Authorization).toBeUndefined();
    expect(headers['Idempotency-Key']).toBeUndefined();
  });

  it('converts the backend error body into an ApiError with code and field errors', async () => {
    stubFetch(400, {
      timestamp: '2026-12-22T10:00:00Z',
      status: 400,
      error: 'Bad Request',
      code: 'VALIDATION_FAILED',
      message: 'Validation failed',
      path: '/api/groups/7/expenses',
      fieldErrors: [{ field: 'amountMinor', message: 'must be greater than 0' }],
    });

    await expect(
      apiRequest('/api/groups/7/expenses', { method: 'POST', body: {} }),
    ).rejects.toMatchObject({
      name: 'ApiError',
      status: 400,
      code: 'VALIDATION_FAILED',
      message: 'Validation failed',
      fieldErrors: [{ field: 'amountMinor', message: 'must be greater than 0' }],
    });
  });

  it('calls the unauthorized handler on 401 for authenticated requests only', async () => {
    const handler = vi.fn();
    setUnauthorizedHandler(handler);

    stubFetch(401, { code: 'UNAUTHORIZED', message: 'Token expired' });
    await expect(apiRequest('/api/users/me')).rejects.toBeInstanceOf(ApiError);
    expect(handler).toHaveBeenCalledTimes(1);

    handler.mockClear();
    await expect(
      apiRequest('/api/auth/login', { method: 'POST', body: {}, anonymous: true }),
    ).rejects.toBeInstanceOf(ApiError);
    expect(handler).not.toHaveBeenCalled();
  });

  it('reports a network failure as an ApiError with status 0', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    await expect(apiRequest('/api/users/me')).rejects.toMatchObject({
      status: 0,
      code: 'NETWORK_ERROR',
      message: expect.stringContaining('Cannot reach the SettleX server'),
    });
  });
});

describe('newIdempotencyKey', () => {
  it('returns unique non-empty keys', () => {
    const keys = new Set(Array.from({ length: 20 }, () => newIdempotencyKey()));
    expect(keys.size).toBe(20);
    for (const key of keys) {
      expect(key.length).toBeGreaterThan(8);
    }
  });
});
