import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Injectable } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Observable, Subject } from 'rxjs';
import { AppNotification } from './models';
import { NotificationCenter } from './notification-center';
import { SseMessage } from './sse';

/** Replaces the network stream with a Subject the test controls. */
@Injectable()
class TestNotificationCenter extends NotificationCenter {
  readonly server = new Subject<SseMessage>();
  protected override connect(): Observable<SseMessage> {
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
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: NotificationCenter, useClass: TestNotificationCenter },
      ],
    });
    center = TestBed.inject(NotificationCenter) as TestNotificationCenter;
    http = TestBed.inject(HttpTestingController);
    center.start();
    http.expectOne((r) => r.url === '/api/notifications').flush({ unread: 1, items: [notification('old')] });
  });

  afterEach(() => {
    center.stop();
    http.verify();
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
