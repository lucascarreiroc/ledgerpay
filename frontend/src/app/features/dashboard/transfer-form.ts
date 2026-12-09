import { CurrencyPipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { finalize } from 'rxjs';
import { newIdempotencyKey, shortId, UUID_PATTERN } from '../../core/idempotency';
import { LedgerApi } from '../../core/ledger-api';
import { Account, ExchangeRate, Transfer } from '../../core/models';
import { describeError } from '../../core/problem';

/**
 * Transfer form with safe retries: the Idempotency-Key is kept while the user resubmits the same data
 * (e.g. after a timeout), so the server never executes it twice. Editing any field creates a new key.
 */
@Component({
  selector: 'app-transfer-form',
  imports: [ReactiveFormsModule, CurrencyPipe, DecimalPipe],
  template: `
    <form [formGroup]="form" (ngSubmit)="submit()">
      <label>
        <!-- aria-labelledby: otherwise screen readers read the option texts as part of the label -->
        <span id="transfer-source-label">De</span>
        <select formControlName="sourceAccountId" aria-labelledby="transfer-source-label">
          <option value="" disabled>Selecione uma conta</option>
          @for (account of accounts(); track account.id) {
            <option [value]="account.id">
              {{ account.currency }} {{ short(account.id) }} — {{ account.balance | currency: account.currency }}
            </option>
          }
        </select>
      </label>

      <label>
        Para (ID da conta)
        <input formControlName="destinationAccountId" placeholder="00000000-0000-0000-0000-000000000000"
               list="own-accounts" spellcheck="false" />
        <datalist id="own-accounts">
          @for (account of accounts(); track account.id) {
            <option [value]="account.id">{{ account.currency }} {{ short(account.id) }}</option>
          }
        </datalist>
        @if (form.controls.destinationAccountId.touched && form.controls.destinationAccountId.invalid) {
          <small class="field-error">Informe um ID de conta válido.</small>
        } @else {
          <small class="muted">Se a conta de destino for de outra moeda, o valor é convertido pela cotação atual.</small>
        }
      </label>

      <div class="row">
        <label>
          Valor {{ currency() ? '(' + currency() + ')' : '' }}
          <input type="number" formControlName="amount" min="0.01" step="0.01" inputmode="decimal" />
        </label>
        <label>
          Descrição
          <input formControlName="description" maxlength="140" placeholder="Opcional" />
        </label>
      </div>

      @if (conversion(); as c) {
        <p class="conversion" data-testid="conversion">
          @if (c.estimate !== null) {
            Chega ≈ <strong>{{ c.estimate | currency: c.to }}</strong> na conta de destino.
          }
          <span class="muted">1 {{ c.from }} = {{ c.rate | number: '1.2-8' }} {{ c.to }}</span>
        </p>
      }

      @if (error()) {
        <p class="alert error" role="alert">{{ error() }}</p>
      }
      @if (lastTransfer(); as t) {
        <p class="alert success" role="status">
          Transferência de {{ t.amount | currency: t.currency }} realizada.
          @if (t.exchangeRate) {
            Chegaram {{ t.destinationAmount | currency: t.destinationCurrency }}.
          }
        </p>
      }

      <button class="primary" type="submit" [disabled]="form.invalid || submitting()">
        {{ submitting() ? 'Enviando…' : 'Transferir' }}
      </button>
    </form>
  `,
})
export class TransferForm {
  private readonly api = inject(LedgerApi);

  readonly accounts = input.required<Account[]>();
  readonly rates = input<ExchangeRate[]>([]);
  readonly transferred = output<Transfer>();
  /** The server rejected the rate shown: the parent should reload the rates. */
  readonly ratesStale = output<void>();

  protected readonly submitting = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly lastTransfer = signal<Transfer | null>(null);
  protected readonly short = shortId;

  readonly form = inject(NonNullableFormBuilder).group({
    sourceAccountId: ['', Validators.required],
    destinationAccountId: ['', [Validators.required, Validators.pattern(UUID_PATTERN)]],
    amount: [null as number | null, [Validators.required, Validators.min(0.01)]],
    description: ['', Validators.maxLength(140)],
  });

  private readonly sourceId = toSignal(this.form.controls.sourceAccountId.valueChanges, { initialValue: '' });
  private readonly destinationId = toSignal(this.form.controls.destinationAccountId.valueChanges, {
    initialValue: '',
  });
  private readonly amount = toSignal(this.form.controls.amount.valueChanges, { initialValue: null });
  protected readonly currency = computed(
    () => this.accounts().find((a) => a.id === this.sourceId())?.currency ?? null,
  );

  /**
   * Preview when sending to one of the user's own accounts in another currency (other people's account
   * currencies are not visible to us). The server does the real, exactly rounded conversion.
   */
  protected readonly conversion = computed(() => {
    const from = this.currency();
    const to = this.accounts().find((a) => a.id === this.destinationId().trim())?.currency;
    if (!from || !to || from === to) {
      return null;
    }
    const rate = this.rates().find((r) => r.base === from && r.quote === to)?.rate;
    if (rate === undefined) {
      return null;
    }
    const amount = this.amount();
    const estimate = amount && amount > 0 ? Math.round(amount * rate * 100) / 100 : null;
    return { from, to, rate, estimate };
  });

  /** Exposed for tests. */
  idempotencyKey = newIdempotencyKey();

  constructor() {
    this.form.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      if (!this.submitting()) {
        this.idempotencyKey = newIdempotencyKey();
      }
    });
  }

  submit(): void {
    const currency = this.currency();
    const expectedExchangeRate = this.conversion()?.rate;
    const { sourceAccountId, destinationAccountId, amount, description } = this.form.getRawValue();
    if (this.form.invalid || !currency || amount === null) {
      this.form.markAllAsTouched();
      return;
    }

    this.submitting.set(true);
    this.error.set(null);
    this.lastTransfer.set(null);
    this.api
      .transfer(
        {
          sourceAccountId,
          destinationAccountId,
          amount,
          currency,
          description: description || undefined,
          ...(expectedExchangeRate !== undefined ? { expectedExchangeRate } : {}),
        },
        this.idempotencyKey,
      )
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: (transfer) => {
          this.lastTransfer.set(transfer);
          this.transferred.emit(transfer);
          this.form.patchValue({ amount: null, description: '' }); // also rotates the key
        },
        error: (err) => {
          this.error.set(describeError(err));
          if (err?.error?.code === 'exchange-rate-changed') {
            this.ratesStale.emit();
          }
        },
      });
  }
}
