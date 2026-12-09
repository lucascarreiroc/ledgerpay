import { inject, Injectable, signal } from '@angular/core';
import { defer, map, Observable, retry, repeat, Subject, Subscription, switchMap, tap, throwError, timer } from 'rxjs';
import { AuthStore } from './auth-store';
import { LedgerApi } from './ledger-api';
import { AppNotification, NotificationsFeed } from './models';
import { SseHttpError, SseMessage, sseStream } from './sse';

const STREAM_URL = '/api/notifications/stream';
const MAX_ITEMS = 15;

/**
 * Single source of truth for notifications. Loads the history once, then receives new ones in real time
 * through Server-Sent Events. If the connection drops it reconnects with exponential backoff and reloads
 * the history, so nothing created while offline is missed.
 */
@Injectable({ providedIn: 'root' })
export class NotificationCenter {
  private readonly api = inject(LedgerApi);
  private readonly auth = inject(AuthStore);
  private readonly arrivalsSubject = new Subject<AppNotification>();
  private subscription: Subscription | null = null;

  readonly feed = signal<NotificationsFeed>({ unread: 0, items: [] });
  readonly connected = signal(false);
  /** Emits each notification pushed by the server (used e.g. to refresh balances). */
  readonly arrivals = this.arrivalsSubject.asObservable();

  start(): void {
    if (this.subscription) {
      return;
    }
    this.subscription = defer(() => this.api.notifications())
      .pipe(
        tap((feed) => this.feed.set(feed)),
        switchMap(() => this.connect()),
        tap({ complete: () => this.connected.set(false), error: () => this.connected.set(false) }),
        repeat({ delay: () => timer(1000) }), // server closed the stream normally: reconnect
        retry({ delay: (error, attempt) => this.retryDelay(error, attempt), resetOnSuccess: true }),
      )
      .subscribe({
        next: (message) => this.handle(message),
        // Only when the session could not be renewed: forget it so the next login starts again.
        error: () => (this.subscription = null),
      });
  }

  stop(): void {
    this.subscription?.unsubscribe();
    this.subscription = null;
    this.connected.set(false);
    this.feed.set({ unread: 0, items: [] });
  }

  markAllRead(): void {
    if (this.feed().unread === 0) {
      return;
    }
    this.api.markNotificationsRead().subscribe(() =>
      this.feed.update((feed) => ({ unread: 0, items: feed.items.map((n) => ({ ...n, read: true })) })),
    );
  }

  /** Overridable in tests. */
  protected connect(): Observable<SseMessage> {
    const token = this.auth.token();
    return token ? sseStream(STREAM_URL, token) : throwError(() => new SseHttpError(401));
  }

  private handle(message: SseMessage): void {
    if (message.event === 'connected') {
      this.connected.set(true);
      return;
    }
    if (message.event !== 'notification') {
      return;
    }
    const notification = JSON.parse(message.data) as AppNotification;
    this.feed.update((feed) =>
      feed.items.some((n) => n.id === notification.id)
        ? feed
        : { unread: feed.unread + 1, items: [notification, ...feed.items].slice(0, MAX_ITEMS) },
    );
    this.arrivalsSubject.next(notification);
  }

  private retryDelay(error: unknown, attempt: number): Observable<number> {
    if (error instanceof SseHttpError && error.status === 401) {
      // Access token expired: renew it and reconnect at once. If renewing fails the session ends.
      if (this.auth.canRefresh()) {
        return this.auth.refresh().pipe(map(() => 0));
      }
      this.auth.endSession();
      return throwError(() => error);
    }
    return timer(Math.min(30_000, 1000 * 2 ** (attempt - 1))); // 1s, 2s, 4s... up to 30s
  }
}
