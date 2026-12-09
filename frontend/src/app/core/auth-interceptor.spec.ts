import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { vi } from 'vitest';
import { authInterceptor } from './auth-interceptor';
import { AuthStore } from './auth-store';
import { fakeToken } from './testing';

describe('authInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let store: AuthStore;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
    store = TestBed.inject(AuthStore);
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);

    store.login('a@b.dev', 'password1').subscribe();
    backend.expectOne('/api/auth/login').flush(session(9999999999, 'r-1'));
  });

  const session = (exp: number, refreshToken: string) => ({
    accessToken: fakeToken({ sub: refreshToken, exp }),
    expiresIn: 900,
    refreshToken,
    refreshExpiresIn: 604800,
  });

  afterEach(() => backend.verify());

  it('adds the bearer token to API requests', () => {
    http.get('/api/accounts').subscribe();
    const req = backend.expectOne('/api/accounts');
    expect(req.request.headers.get('Authorization')).toBe(`Bearer ${store.token()}`);
    req.flush([]);
  });

  it('does not send the token to auth endpoints or other hosts', () => {
    http.post('/api/auth/login', {}).subscribe();
    http.get('https://example.com/data').subscribe();
    expect(backend.expectOne('/api/auth/login').request.headers.has('Authorization')).toBe(false);
    expect(backend.expectOne('https://example.com/data').request.headers.has('Authorization')).toBe(false);
  });

  it('renews the token once and retries when the API answers 401', () => {
    let result: unknown;
    http.get('/api/accounts').subscribe((body) => (result = body));
    backend.expectOne('/api/accounts').flush(null, { status: 401, statusText: 'Unauthorized' });

    const refresh = backend.expectOne('/api/auth/refresh');
    expect(refresh.request.body).toEqual({ refreshToken: 'r-1' });
    refresh.flush(session(9999999999, 'r-2'));

    const retried = backend.expectOne('/api/accounts');
    expect(retried.request.headers.get('Authorization')).toBe(`Bearer ${store.token()}`);
    retried.flush(['ok']);
    expect(result).toEqual(['ok']);
  });

  it('renews an expired token before sending, with a single refresh for concurrent requests', () => {
    store.endSession();
    store.login('a@b.dev', 'password1').subscribe();
    backend.expectOne('/api/auth/login').flush(session(Math.floor(Date.now() / 1000) - 5, 'r-old'));

    http.get('/api/accounts').subscribe();
    http.get('/api/transfers').subscribe();
    backend.expectOne('/api/auth/refresh').flush(session(9999999999, 'r-new'));

    for (const url of ['/api/accounts', '/api/transfers']) {
      const req = backend.expectOne(url);
      expect(req.request.headers.get('Authorization')).toBe(`Bearer ${store.token()}`);
      req.flush([]);
    }
  });

  it('retries with the current token when another request already renewed it', () => {
    http.get('/api/accounts').subscribe();
    http.get('/api/transfers').subscribe();
    backend.expectOne('/api/accounts').flush(null, { status: 401, statusText: 'Unauthorized' });
    backend.expectOne('/api/auth/refresh').flush(session(9999999999, 'r-2'));
    backend.expectOne('/api/accounts').flush([]);

    // This one was sent with the old token and fails after the renewal: no second refresh.
    backend.expectOne('/api/transfers').flush(null, { status: 401, statusText: 'Unauthorized' });
    const retried = backend.expectOne('/api/transfers');
    expect(retried.request.headers.get('Authorization')).toBe(`Bearer ${store.token()}`);
    retried.flush([]);
  });

  it('ends the session when the refresh token is rejected', () => {
    let failed = false;
    http.get('/api/accounts').subscribe({ error: () => (failed = true) });
    backend.expectOne('/api/accounts').flush(null, { status: 401, statusText: 'Unauthorized' });
    backend.expectOne('/api/auth/refresh').flush(null, { status: 401, statusText: 'Unauthorized' });

    expect(failed).toBe(true);
    expect(store.token()).toBeNull();
    expect(store.canRefresh()).toBe(false);
  });

  it('ends the session on 401 when there is no refresh token', () => {
    sessionStorage.clear();
    store.endSession();
    http.get('/api/accounts').subscribe({ error: () => undefined });
    backend.expectOne('/api/accounts').flush(null, { status: 401, statusText: 'Unauthorized' });

    expect(store.isAuthenticated()).toBe(false);
  });
});
