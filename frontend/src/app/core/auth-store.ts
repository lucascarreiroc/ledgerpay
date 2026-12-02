import { HttpClient } from '@angular/common/http';
import { computed, inject, Injectable, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, map, switchMap, tap } from 'rxjs';

interface TokenResponse {
  accessToken: string;
  expiresIn: number;
}

export interface SessionUser {
  id: string;
  email: string;
  roles: string[];
  expiresAt: number;
}

const STORAGE_KEY = 'ledgerpay.token';

/**
 * Holds the JWT and exposes the session as signals. The token lives in sessionStorage (cleared when
 * the tab closes). Trade-off: an httpOnly cookie would protect it from XSS, but this API is a
 * stateless bearer-token API by design.
 */
@Injectable({ providedIn: 'root' })
export class AuthStore {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly tokenState = signal<string | null>(readToken());

  readonly token = this.tokenState.asReadonly();
  readonly user = computed(() => decode(this.tokenState()));
  readonly isAuthenticated = computed(() => {
    const user = this.user();
    return user !== null && user.expiresAt > Date.now();
  });

  login(email: string, password: string): Observable<void> {
    return this.http.post<TokenResponse>('/api/auth/login', { email, password }).pipe(
      tap((res) => this.store(res.accessToken)),
      map(() => undefined),
    );
  }

  register(email: string, password: string): Observable<void> {
    return this.http
      .post('/api/auth/register', { email, password })
      .pipe(switchMap(() => this.login(email, password)));
  }

  logout(): void {
    this.store(null);
    void this.router.navigate(['/login']);
  }

  private store(token: string | null): void {
    this.tokenState.set(token);
    try {
      if (token) {
        sessionStorage.setItem(STORAGE_KEY, token);
      } else {
        sessionStorage.removeItem(STORAGE_KEY);
      }
    } catch {
      // storage unavailable (private mode): the session simply won't survive a reload
    }
  }
}

function readToken(): string | null {
  try {
    return sessionStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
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
