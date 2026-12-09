import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { computed, inject, Injectable, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, catchError, finalize, map, shareReplay, switchMap, tap, throwError } from 'rxjs';

interface TokenResponse {
  accessToken: string;
  expiresIn: number;
  refreshToken: string;
  refreshExpiresIn: number;
}

export interface SessionUser {
  id: string;
  email: string;
  roles: string[];
  expiresAt: number;
}

const ACCESS_KEY = 'ledgerpay.token';
const REFRESH_KEY = 'ledgerpay.refresh';
/** Renew a little before the access token expires, so a request never leaves with a dying token. */
const EXPIRY_MARGIN_MS = 10_000;

/**
 * Holds the session and exposes it as signals. The access token is short-lived (15 min) and is renewed
 * with the refresh token, which the server rotates on every use. Both live in sessionStorage (cleared
 * when the tab closes). Trade-off: an httpOnly cookie would protect the refresh token from XSS, but this
 * API is a stateless bearer-token API by design; rotation with reuse detection limits what a stolen
 * refresh token is worth.
 */
@Injectable({ providedIn: 'root' })
export class AuthStore {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly tokenState = signal<string | null>(read(ACCESS_KEY));
  private readonly refreshState = signal<string | null>(read(REFRESH_KEY));
  private refreshing: Observable<string> | null = null;

  readonly token = this.tokenState.asReadonly();
  readonly user = computed(() => decode(this.tokenState()));
  /** Logged in while the access token is valid or can still be renewed. */
  readonly isAuthenticated = computed(() => {
    const user = this.user();
    return user !== null && (this.refreshState() !== null || user.expiresAt > Date.now());
  });

  login(email: string, password: string): Observable<void> {
    return this.http.post<TokenResponse>('/api/auth/login', { email, password }).pipe(
      tap((res) => this.store(res.accessToken, res.refreshToken ?? null)),
      map(() => undefined),
    );
  }

  register(email: string, password: string): Observable<void> {
    return this.http
      .post('/api/auth/register', { email, password })
      .pipe(switchMap(() => this.login(email, password)));
  }

  canRefresh(): boolean {
    return this.refreshState() !== null;
  }

  /** True when the access token is missing or about to expire. */
  accessTokenExpired(): boolean {
    const user = this.user();
    return user === null || user.expiresAt - EXPIRY_MARGIN_MS <= Date.now();
  }

  /**
   * Exchanges the refresh token for new tokens and emits the new access token. Concurrent callers share
   * one request: the server accepts each refresh token only once, so a second request with the same
   * token would be treated as theft and end the session.
   */
  refresh(): Observable<string> {
    const refreshToken = this.refreshState();
    if (!refreshToken) {
      return throwError(() => new HttpErrorResponse({ status: 401, statusText: 'No refresh token' }));
    }
    if (!this.refreshing) {
      this.refreshing = this.http.post<TokenResponse>('/api/auth/refresh', { refreshToken }).pipe(
        tap((res) => this.store(res.accessToken, res.refreshToken ?? null)),
        map((res) => res.accessToken),
        catchError((error: unknown) => {
          // Rejected (expired, revoked, reused): the session is over. Network errors keep it.
          if (error instanceof HttpErrorResponse && (error.status === 401 || error.status === 400)) {
            this.endSession();
          }
          return throwError(() => error);
        }),
        finalize(() => (this.refreshing = null)),
        shareReplay(1),
      );
    }
    return this.refreshing;
  }

  /** Revokes the session on the server (best effort) and forgets it here. */
  logout(): void {
    const refreshToken = this.refreshState();
    if (refreshToken) {
      this.http.post('/api/auth/logout', { refreshToken }).subscribe({ error: () => undefined });
    }
    this.endSession();
  }

  /** Forgets the session without calling the server (it was already rejected). */
  endSession(): void {
    this.store(null, null);
    void this.router.navigate(['/login']);
  }

  private store(token: string | null, refreshToken: string | null): void {
    this.tokenState.set(token);
    this.refreshState.set(refreshToken);
    write(ACCESS_KEY, token);
    write(REFRESH_KEY, refreshToken);
  }
}

function read(key: string): string | null {
  try {
    return sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function write(key: string, value: string | null): void {
  try {
    if (value) {
      sessionStorage.setItem(key, value);
    } else {
      sessionStorage.removeItem(key);
    }
  } catch {
    // storage unavailable (private mode): the session simply won't survive a reload
  }
}

/** Reads the JWT payload. The signature is verified by the server, never trusted on the client. */
export function decode(token: string | null): SessionUser | null {
  if (!token) {
    return null;
  }
  try {
    const base64 = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const payload = JSON.parse(atob(base64));
    return { id: payload.sub, email: payload.email, roles: payload.roles ?? [], expiresAt: payload.exp * 1000 };
  } catch {
    return null;
  }
}
