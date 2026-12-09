import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import {
  Account,
  Currency,
  ExchangeRate,
  LedgerEntry,
  NotificationsFeed,
  Page,
  Transfer,
  TransferRequest,
} from './models';

@Injectable({ providedIn: 'root' })
export class LedgerApi {
  private readonly http = inject(HttpClient);

  accounts(): Observable<Account[]> {
    return this.http.get<Account[]>('/api/accounts');
  }

  account(id: string): Observable<Account> {
    return this.http.get<Account>(`/api/accounts/${id}`);
  }

  openAccount(currency: Currency): Observable<Account> {
    return this.http.post<Account>('/api/accounts', { currency });
  }

  statement(id: string, page: number, size = 10): Observable<Page<LedgerEntry>> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<Page<LedgerEntry>>(`/api/accounts/${id}/statement`, { params });
  }

  /** The caller owns the Idempotency-Key so it can resend the same key when retrying. */
  deposit(accountId: string, amount: number, currency: Currency, idempotencyKey: string): Observable<Transfer> {
    return this.http.post<Transfer>(
      `/api/accounts/${accountId}/deposits`,
      { amount, currency },
      { headers: { 'Idempotency-Key': idempotencyKey } },
    );
  }

  transfer(request: TransferRequest, idempotencyKey: string): Observable<Transfer> {
    return this.http.post<Transfer>('/api/transfers', request, {
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  }

  exchangeRates(): Observable<ExchangeRate[]> {
    return this.http.get<ExchangeRate[]>('/api/exchange-rates');
  }

  notifications(): Observable<NotificationsFeed> {
    return this.http.get<NotificationsFeed>('/api/notifications', { params: { limit: 15 } });
  }

  markNotificationsRead(): Observable<void> {
    return this.http.post<void>('/api/notifications/read-all', null);
  }
}
