import { HttpErrorResponse, HttpHandlerFn, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, of, switchMap, throwError } from 'rxjs';
import { AuthStore } from './auth-store';

/**
 * Adds the bearer token to API calls. An expired access token is renewed before the request leaves; if
 * the server still answers 401 (e.g. clock skew) the token is renewed once and the request retried.
 * When renewing fails the session ends.
 */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthStore);
  const needsToken = req.url.startsWith('/api/') && !req.url.startsWith('/api/auth/');
  if (!needsToken) {
    return next(req);
  }

  const renewFirst = auth.accessTokenExpired() && auth.canRefresh();
  const token$ = renewFirst ? auth.refresh() : of(auth.token());

  let sentWith: string | null = null;
  return token$.pipe(
    switchMap((token) => send(req, next, (sentWith = token))),
    catchError((error: unknown) => {
      if (!(error instanceof HttpErrorResponse) || error.status !== 401 || renewFirst) {
        return throwError(() => error);
      }
      const current = auth.token();
      if (current && current !== sentWith) {
        return send(req, next, current); // another request renewed the token meanwhile
      }
      if (!auth.canRefresh()) {
        auth.endSession();
        return throwError(() => error);
      }
      return auth.refresh().pipe(switchMap((token) => send(req, next, token)));
    }),
  );
};

function send(req: HttpRequest<unknown>, next: HttpHandlerFn, token: string | null) {
  return next(token ? req.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : req);
}
