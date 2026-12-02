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
    backend.expectOne('/api/auth/login').flush({ accessToken: fakeToken({ exp: 9999999999 }), expiresIn: 600 });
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

  it('logs out when the API answers 401', () => {
    http.get('/api/accounts').subscribe({ error: () => undefined });
    backend.expectOne('/api/accounts').flush(null, { status: 401, statusText: 'Unauthorized' });

    expect(store.token()).toBeNull();
  });
});
