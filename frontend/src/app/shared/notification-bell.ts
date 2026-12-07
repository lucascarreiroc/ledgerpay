import { CurrencyPipe, DatePipe } from '@angular/common';
import { Component, inject, OnDestroy, OnInit, signal } from '@angular/core';
import { shortId } from '../core/idempotency';
import { AppNotification } from '../core/models';
import { NotificationCenter } from '../core/notification-center';

/** Notifications arrive in real time through Server-Sent Events (see NotificationCenter). */
@Component({
  selector: 'app-notification-bell',
  imports: [CurrencyPipe, DatePipe],
  template: `
    <div class="bell">
      <button type="button" class="icon-button" (click)="toggle()" [attr.aria-expanded]="open()"
              [attr.aria-label]="'Notificações' + (center.connected() ? '' : ' (reconectando)')">
        🔔
        @if (center.feed().unread > 0) {
          <span class="count">{{ center.feed().unread }}</span>
        }
        <span class="live" [class.on]="center.connected()" aria-hidden="true"></span>
      </button>
      @if (open()) {
        <div class="dropdown card">
          <h3>Notificações</h3>
          @for (n of center.feed().items; track n.id) {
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
export class NotificationBell implements OnInit, OnDestroy {
  protected readonly center = inject(NotificationCenter);
  protected readonly open = signal(false);

  ngOnInit(): void {
    this.center.start();
  }

  ngOnDestroy(): void {
    this.center.stop(); // the bell only exists while logged in
  }

  protected toggle(): void {
    this.open.update((v) => !v);
    if (this.open()) {
      this.center.markAllRead();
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
