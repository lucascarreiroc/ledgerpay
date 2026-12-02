import { CurrencyPipe, DatePipe } from '@angular/common';
import { Component, effect, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';
import { shortId } from '../../core/idempotency';
import { LedgerApi } from '../../core/ledger-api';
import { Account, LedgerEntry, Page } from '../../core/models';
import { describeError } from '../../core/problem';
import { CopyButton } from '../../shared/copy-button';

@Component({
  selector: 'app-statement',
  imports: [CurrencyPipe, DatePipe, RouterLink, CopyButton],
  template: `
    <a routerLink="/" class="back">← Voltar</a>

    @if (account(); as acc) {
      <header class="page-header">
        <div>
          <h1>Extrato <span class="badge">{{ acc.currency }}</span></h1>
          <p class="muted mono">{{ acc.id }} <app-copy-button [value]="acc.id" label="Copiar" /></p>
        </div>
        <div class="total">
          <span class="muted">Saldo atual</span>
          <strong>{{ acc.balance | currency: acc.currency }}</strong>
        </div>
      </header>
    }

    @if (error()) {
      <p class="alert error" role="alert">{{ error() }}</p>
    }

    @if (entries(); as p) {
      <div class="card table-card">
        <table>
          <thead>
            <tr>
              <th>Data</th>
              <th>Tipo</th>
              <th>Transferência</th>
              <th class="num">Valor</th>
              <th class="num">Saldo após</th>
            </tr>
          </thead>
          <tbody>
            @for (e of p.content; track e.id) {
              <tr>
                <td>{{ e.createdAt | date: 'dd/MM/yyyy HH:mm:ss' }}</td>
                <td>
                  <span class="pill" [class.credit]="e.direction === 'CREDIT'" [class.debit]="e.direction === 'DEBIT'">
                    {{ e.direction === 'CREDIT' ? 'Crédito' : 'Débito' }}
                  </span>
                </td>
                <td class="mono muted">{{ short(e.transferId) }}</td>
                <td class="num" [class.credit]="e.direction === 'CREDIT'" [class.debit]="e.direction === 'DEBIT'">
                  {{ e.direction === 'DEBIT' ? '−' : '+' }}{{ e.amount | currency: e.currency }}
                </td>
                <td class="num">{{ e.balanceAfter | currency: e.currency }}</td>
              </tr>
            } @empty {
              <tr><td colspan="5" class="muted center">Nenhum lançamento ainda.</td></tr>
            }
          </tbody>
        </table>
      </div>

      @if (p.totalPages > 1) {
        <nav class="pager" aria-label="Paginação">
          <button type="button" (click)="page.set(p.page - 1)" [disabled]="p.page === 0">Anterior</button>
          <span>Página {{ p.page + 1 }} de {{ p.totalPages }}</span>
          <button type="button" (click)="page.set(p.page + 1)" [disabled]="p.page + 1 >= p.totalPages">Próxima</button>
        </nav>
      }
    }
  `,
})
export class Statement {
  private readonly api = inject(LedgerApi);

  /** Bound from the route parameter (withComponentInputBinding). */
  readonly id = input.required<string>();

  protected readonly page = signal(0);
  protected readonly account = signal<Account | null>(null);
  protected readonly entries = signal<Page<LedgerEntry> | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly short = shortId;

  constructor() {
    effect((onCleanup) => {
      const id = this.id();
      const page = this.page();
      const sub = forkJoin([this.api.account(id), this.api.statement(id, page)]).subscribe({
        next: ([account, entries]) => {
          this.account.set(account);
          this.entries.set(entries);
        },
        error: (err) => this.error.set(describeError(err)),
      });
      onCleanup(() => sub.unsubscribe());
    });
  }
}
