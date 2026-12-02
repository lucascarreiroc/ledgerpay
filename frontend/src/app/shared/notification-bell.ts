import { CurrencyPipe, DatePipe } from '@angular/common';
import { Component, DestroyRef, inject, OnInit, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, EMPTY, switchMap, timer } from 'rxjs';
import { shortId } from '../core/idempotency';
import { LedgerApi } from '../core/ledger-api';
import { AppNotification, NotificationsFeed } from '../core/models';

/**
 * Notifications are produced asynchronously (outbox -> Kafka -> consumer), so the bell polls the API.
 * A WebSocket/SSE push would be the next step.
 */
@Component({
  selector: 'app-notification-bell',
  imports: [CurrencyPipe, DatePipe],
  template: `
    <div class="bell">
      <button type="button" class="icon-button" (click)="toggle()" [attr.aria-expanded]="open()"
              aria-label="Notificações">
        🔔
        @if (feed().unread > 0) {
          <span class="count">{{ feed().unread }}</span>
        }
      </button>
      @if (open()) {
        <div class="dropdown card">
          <h3>Notificações</h3>
          @for (n of feed().items; track n.id) {
            <div class="notification" [class.unread]="!n.read">
              <p>{{ text(n) }} <strong>{{ n.amount | currency: n.currency }}</strong>{{ suffix(n) }}</p>
              <small class="muted">{{ n.createdAt | date: 'dd/MM HH:mm' }}</small>
            </div>
          } @empty {
            <p class="muted small">Nada por aqui ainda.</p>
          }
        </div>
      }
    </div>
  `,
})
export class NotificationBell implements OnInit {
  private readonly api = inject(LedgerApi);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly feed = signal<NotificationsFeed>({ unread: 0, items: [] });
  protected readonly open = signal(false);

  ngOnInit(): void {
    timer(0, 5000)
      .pipe(
        switchMap(() => this.api.notifications().pipe(catchError(() => EMPTY))),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((feed) => this.feed.set(feed));
  }

  protected toggle(): void {
    this.open.update((v) => !v);
    if (this.open() && this.feed().unread > 0) {
      this.api.markNotificationsRead().subscribe(() => this.feed.update((f) => ({ ...f, unread: 0 })));
    }
  }

  protected text(n: AppNotification): string {
    switch (n.type) {
      case 'DEPOSIT_CONFIRMED':
        return 'Depósito confirmado:';
      case 'TRANSFER_SENT':
        return 'Você enviou';
      case 'TRANSFER_RECEIVED':
        return 'Você recebeu';
    }
  }

  protected suffix(n: AppNotification): string {
    if (n.type === 'TRANSFER_SENT') return ` para ${shortId(n.counterpartyAccount)}`;
    if (n.type === 'TRANSFER_RECEIVED') return ` de ${shortId(n.counterpartyAccount)}`;
    return '';
  }
}
