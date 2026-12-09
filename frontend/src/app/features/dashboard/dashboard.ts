import { CurrencyPipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { shortId } from '../../core/idempotency';
import { LedgerApi } from '../../core/ledger-api';
import { Account, CURRENCIES, Currency, ExchangeRate } from '../../core/models';
import { NotificationCenter } from '../../core/notification-center';
import { describeError } from '../../core/problem';
import { CopyButton } from '../../shared/copy-button';
import { DepositForm } from './deposit-form';
import { TransferForm } from './transfer-form';

@Component({
  selector: 'app-dashboard',
  imports: [CurrencyPipe, DecimalPipe, FormsModule, RouterLink, TransferForm, DepositForm, CopyButton],
  template: `
    <header class="page-header">
      <div>
        <h1>Minhas contas</h1>
        <p class="muted">Saldo total por moeda</p>
      </div>
      <div class="totals">
        @for (total of totals(); track total.currency) {
          <div class="total">
            <span class="muted">{{ total.currency }}</span>
            <strong>{{ total.amount | currency: total.currency }}</strong>
          </div>
        }
      </div>
    </header>

    @if (error()) {
      <p class="alert error" role="alert">{{ error() }}</p>
    }

    <section class="accounts">
      @for (account of accounts(); track account.id) {
        <article class="card account">
          <div class="account-top">
            <span class="badge">{{ account.currency }}</span>
            <span class="mono muted">{{ short(account.id) }}</span>
            <app-copy-button [value]="account.id" label="Copiar ID" />
          </div>
          <p class="balance">{{ account.balance | currency: account.currency }}</p>
          <a [routerLink]="['/accounts', account.id]">Ver extrato →</a>
        </article>
      } @empty {
        @if (!loading()) {
          <article class="card empty">
            <p>Você ainda não tem contas. Abra a primeira ao lado.</p>
          </article>
        }
      }

      <article class="card account new-account">
        <h2>Nova conta</h2>
        <select [(ngModel)]="newCurrency" aria-label="Moeda da nova conta">
          @for (c of currencies; track c) {
            <option [value]="c">{{ c }}</option>
          }
        </select>
        <button type="button" (click)="open()" [disabled]="opening()">
          {{ opening() ? 'Abrindo…' : 'Abrir conta' }}
        </button>
      </article>
    </section>

    @if (accounts().length > 0) {
      <section class="grid-2">
        <article class="card">
          <h2>Transferir</h2>
          <app-transfer-form
            [accounts]="accounts()"
            [rates]="rates()"
            (transferred)="reload()"
            (ratesStale)="loadRates()"
          />
        </article>
        <article class="card">
          <h2>Depositar</h2>
          <p class="muted small">Simula uma entrada de dinheiro externo (contrapartida: conta de liquidação).</p>
          <app-deposit-form [accounts]="accounts()" (deposited)="reload()" />
        </article>
      </section>

      @if (rates().length > 0) {
        <section class="card rates" aria-labelledby="rates-title">
          <h2 id="rates-title">Câmbio</h2>
          <p class="muted small">Quanto 1 unidade da moeda de origem compra. A diferença entre ida e volta é o spread.</p>
          <ul>
            @for (r of rates(); track r.base + r.quote) {
              <li>
                <span class="mono">1 {{ r.base }} → {{ r.quote }}</span>
                <strong>{{ r.rate | number: '1.2-8' }}</strong>
              </li>
            }
          </ul>
        </section>
      }
    }
  `,
})
export class Dashboard implements OnInit {
  private readonly api = inject(LedgerApi);

  protected readonly accounts = signal<Account[]>([]);
  protected readonly rates = signal<ExchangeRate[]>([]);
  protected readonly loading = signal(true);
  protected readonly opening = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly currencies = CURRENCIES;
  protected readonly short = shortId;
  protected newCurrency: Currency = 'BRL';

  protected readonly totals = computed(() => {
    const sums = new Map<Currency, number>();
    for (const a of this.accounts()) {
      sums.set(a.currency, (sums.get(a.currency) ?? 0) + a.balance);
    }
    return [...sums].map(([currency, amount]) => ({ currency, amount }));
  });

  constructor() {
    // Money received from someone else shows up without reloading the page
    inject(NotificationCenter)
      .arrivals.pipe(takeUntilDestroyed())
      .subscribe(() => this.reload());
  }

  ngOnInit(): void {
    this.reload();
    this.loadRates();
  }

  /** Rates are optional for the page: without them, conversions still work, just without a preview. */
  protected loadRates(): void {
    this.api.exchangeRates().subscribe({
      next: (rates) => this.rates.set(rates),
      error: () => this.rates.set([]),
    });
  }

  protected reload(): void {
    this.api.accounts().subscribe({
      next: (accounts) => {
        this.accounts.set(accounts);
        this.loading.set(false);
      },
      error: (err) => {
        this.error.set(describeError(err));
        this.loading.set(false);
      },
    });
  }

  protected open(): void {
    this.opening.set(true);
    this.api.openAccount(this.newCurrency).subscribe({
      next: (account) => {
        this.accounts.update((list) => [...list, account]);
        this.opening.set(false);
      },
      error: (err) => {
        this.error.set(describeError(err));
        this.opening.set(false);
      },
    });
  }
}
