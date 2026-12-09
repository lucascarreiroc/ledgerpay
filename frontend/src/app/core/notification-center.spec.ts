import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Injectable } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Observable, Subject } from 'rxjs';
import { vi } from 'vitest';
import { AuthStore } from './auth-store';
import { AppNotification } from './models';
import { NotificationCenter } from './notification-center';
import { SseHttpError, SseMessage } from './sse';
import { fakeToken } from './testing';

/** Replaces the network stream with a Subject the test controls. */
@Injectable()
class TestNotificationCenter extends NotificationCenter {
  server = new Subject<SseMessage>();
  protected override connect(): Observable<SseMessage> {
    this.server = new Subject<SseMessage>(); // a fresh connection each time, like the real stream
    return this.server;
  }
}

const notification = (id: string): AppNotification => ({
  id,
  type: 'TRANSFER_RECEIVED',
  transferId: 't-' + id,
  accountId: 'a-1',
  counterpartyAccount: 'a-2',
  amount: 10,
  currency: 'BRL',
  createdAt: '2026-01-01T00:00:00Z',
  read: false,
});

describe('NotificationCenter', () => {
  let center: TestNotificationCenter;
  let http: HttpTestingController;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: NotificationCenter, useClass: TestNotificationCenter },
      ],
    });
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    center = TestBed.inject(NotificationCenter) as TestNotificationCenter;
    http = TestBed.inject(HttpTestingController);
    center.start();
    http.expectOne((r) => r.url === '/api/notifications').flush({ unread: 1, items: [notification('old')] });
  });

  afterEach(() => {
    center.stop();
    http.verify();
  });

  it('renews the access token and reconnects when the stream answers 401', () => {
    TestBed.inject(AuthStore).login('a@b.dev', 'password1').subscribe();
    http.expectOne('/api/auth/login').flush({
      accessToken: fakeToken({ exp: 9999999999 }),
      expiresIn: 900,
      refreshToken: 'r-1',
      refreshExpiresIn: 604800,
    });

    center.server.error(new SseHttpError(401));
    const refresh = http.expectOne('/api/auth/refresh');
    expect(refresh.request.body).toEqual({ refreshToken: 'r-1' });
    refresh.flush({ accessToken: fakeToken({ exp: 9999999999 }), expiresIn: 900, refreshToken: 'r-2', refreshExpiresIn: 604800 });

    // Reconnecting reloads the history, then opens the stream again.
    http.expectOne((r) => r.url === '/api/notifications').flush({ unread: 0, items: [] });
    center.server.next({ event: 'connected', data: 'ok' });
    expect(center.connected()).toBe(true);
    expect(sessionStorage.getItem('ledgerpay.refresh')).toBe('r-2');
  });

  it('ends the session when the stream answers 401 and there is nothing to renew it with', () => {
    const auth = TestBed.inject(AuthStore);
    const endSession = vi.spyOn(auth, 'endSession');

    center.server.error(new SseHttpError(401));

    expect(endSession).toHaveBeenCalled();
    expect(center.connected()).toBe(false);
  });

  it('loads the history, then prepends pushed notifications and counts them as unread', () => {
    center.server.next({ event: 'connected', data: 'ok' });
    center.server.next({ event: 'notification', data: JSON.stringify(notification('new')) });

    expect(center.connected()).toBe(true);
    expect(center.feed().unread).toBe(2);
    expect(center.feed().items.map((n) => n.id)).toEqual(['new', 'old']);
  });

  it('ignores a notification it already has (e.g. pushed again after reconnecting)', () => {
    center.server.next({ event: 'notification', data: JSON.stringify(notification('old')) });
    expect(center.feed().unread).toBe(1);
  });

  it('announces each arrival so other screens can refresh', () => {
    const arrived: string[] = [];
    center.arrivals.subscribe((n) => arrived.push(n.id));

    center.server.next({ event: 'notification', data: JSON.stringify(notification('new')) });

    expect(arrived).toEqual(['new']);
  });

  it('marks everything as read', () => {
    center.markAllRead();
    http.expectOne('/api/notifications/read-all').flush(null);

    expect(center.feed().unread).toBe(0);
    expect(center.feed().items.every((n) => n.read)).toBe(true);
  });
});
