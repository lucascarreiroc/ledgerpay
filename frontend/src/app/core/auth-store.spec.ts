import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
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
  });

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

  it('treats an expired token as logged out', () => {
    const token = fakeToken({ sub: 'u-1', email: 'a@b.dev', exp: Math.floor(Date.now() / 1000) - 1 });
    store.login('a@b.dev', 'password1').subscribe();
    http.expectOne('/api/auth/login').flush({ accessToken: token, expiresIn: 0 });

    expect(store.isAuthenticated()).toBe(false);
  });

  it('register creates the user and then logs in', () => {
    store.register('a@b.dev', 'password1').subscribe();

    http.expectOne('/api/auth/register').flush({ id: 'u-1', email: 'a@b.dev' });
    http.expectOne('/api/auth/login').flush({ accessToken: fakeToken({ exp: 9999999999 }), expiresIn: 600 });

    expect(store.token()).not.toBeNull();
  });
});
