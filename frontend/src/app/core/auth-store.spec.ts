import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { vi } from 'vitest';
import { AuthStore, decode } from './auth-store';
import { fakeToken } from './testing';

describe('AuthStore', () => {
  let store: AuthStore;
  let http: HttpTestingController;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    store = TestBed.inject(AuthStore);
    http = TestBed.inject(HttpTestingController);
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  });

  const loginWith = (exp: number, refreshToken = 'r-1') => {
    store.login('a@b.dev', 'password1').subscribe();
    http.expectOne('/api/auth/login').flush({
      accessToken: fakeToken({ sub: 'u-1', email: 'a@b.dev', exp }),
      expiresIn: 900,
      refreshToken,
      refreshExpiresIn: 604800,
    });
  };

  afterEach(() => http.verify());

  it('decodes the session user from the token payload', () => {
    const exp = Math.floor(Date.now() / 1000) + 600;
    const user = decode(fakeToken({ sub: 'u-1', email: 'a@b.dev', roles: ['USER'], exp }));
    expect(user).toEqual({ id: 'u-1', email: 'a@b.dev', roles: ['USER'], expiresAt: exp * 1000 });
  });

  it('returns null for malformed tokens', () => {
    expect(decode('not-a-jwt')).toBeNull();
  });

  it('stores the token after login and becomes authenticated', () => {
    const token = fakeToken({ sub: 'u-1', email: 'a@b.dev', exp: Math.floor(Date.now() / 1000) + 600 });
    store.login('a@b.dev', 'password1').subscribe();

    http.expectOne('/api/auth/login').flush({ accessToken: token, expiresIn: 600 });

    expect(store.isAuthenticated()).toBe(true);
    expect(sessionStorage.getItem('ledgerpay.token')).toBe(token);
  });

  it('treats an expired token without a refresh token as logged out', () => {
    const token = fakeToken({ sub: 'u-1', email: 'a@b.dev', exp: Math.floor(Date.now() / 1000) - 1 });
    store.login('a@b.dev', 'password1').subscribe();
    http.expectOne('/api/auth/login').flush({ accessToken: token, expiresIn: 0 });

    expect(store.isAuthenticated()).toBe(false);
  });

  it('keeps the session while an expired access token can be renewed', () => {
    loginWith(Math.floor(Date.now() / 1000) - 1);

    expect(sessionStorage.getItem('ledgerpay.refresh')).toBe('r-1');
    expect(store.accessTokenExpired()).toBe(true);
    expect(store.isAuthenticated()).toBe(true);
  });

  it('refresh stores the rotated tokens', () => {
    loginWith(Math.floor(Date.now() / 1000) - 1);
    let renewed = '';
    store.refresh().subscribe((token) => (renewed = token));

    const newToken = fakeToken({ sub: 'u-1', exp: 9999999999 });
    http.expectOne('/api/auth/refresh').flush({ accessToken: newToken, expiresIn: 900, refreshToken: 'r-2', refreshExpiresIn: 1 });

    expect(renewed).toBe(newToken);
    expect(store.accessTokenExpired()).toBe(false);
    expect(sessionStorage.getItem('ledgerpay.refresh')).toBe('r-2');
  });

  it('a network error while refreshing keeps the session, a rejection ends it', () => {
    loginWith(9999999999);
    store.refresh().subscribe({ error: () => undefined });
    http.expectOne('/api/auth/refresh').error(new ProgressEvent('offline'));
    expect(store.canRefresh()).toBe(true);

    store.refresh().subscribe({ error: () => undefined });
    http.expectOne('/api/auth/refresh').flush(null, { status: 401, statusText: 'Unauthorized' });
    expect(store.canRefresh()).toBe(false);
    expect(store.token()).toBeNull();
  });

  it('refresh fails right away without a refresh token', () => {
    let failed = false;
    store.refresh().subscribe({ error: () => (failed = true) });
    expect(failed).toBe(true);
  });

  it('logout revokes the session on the server and forgets it', () => {
    loginWith(9999999999);
    store.logout();

    expect(http.expectOne('/api/auth/logout').request.body).toEqual({ refreshToken: 'r-1' });
    expect(store.token()).toBeNull();
    expect(sessionStorage.getItem('ledgerpay.refresh')).toBeNull();
  });

  it('register creates the user and then logs in', () => {
    store.register('a@b.dev', 'password1').subscribe();

    http.expectOne('/api/auth/register').flush({ id: 'u-1', email: 'a@b.dev' });
    http.expectOne('/api/auth/login').flush({ accessToken: fakeToken({ exp: 9999999999 }), expiresIn: 600 });

    expect(store.token()).not.toBeNull();
  });
});
