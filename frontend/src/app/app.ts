import { Component, inject } from '@angular/core';
import { RouterLink, RouterOutlet } from '@angular/router';
import { AuthStore } from './core/auth-store';
import { NotificationBell } from './shared/notification-bell';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, NotificationBell],
  template: `
    @if (auth.isAuthenticated()) {
      <nav class="topbar">
        <a routerLink="/" class="brand"><span class="brand-mark">◆</span> LedgerPay</a>
        <div class="topbar-actions">
          <app-notification-bell />
          <span class="muted email">{{ auth.user()?.email }}</span>
          <button type="button" class="link-button" (click)="auth.logout()">Sair</button>
        </div>
      </nav>
    }
    <main class="container">
      <router-outlet />
    </main>
  `,
})
export class App {
  protected readonly auth = inject(AuthStore);
}
