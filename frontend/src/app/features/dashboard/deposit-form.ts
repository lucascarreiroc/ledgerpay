import { Component, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { finalize } from 'rxjs';
import { newIdempotencyKey, shortId } from '../../core/idempotency';
import { LedgerApi } from '../../core/ledger-api';
import { Account, Transfer } from '../../core/models';
import { describeError } from '../../core/problem';

@Component({
  selector: 'app-deposit-form',
  imports: [ReactiveFormsModule],
  template: `
    <form [formGroup]="form" (ngSubmit)="submit()">
      <div class="row">
        <label>
          <span id="deposit-account-label">Conta</span>
          <select formControlName="accountId" aria-labelledby="deposit-account-label">
            <option value="" disabled>Selecione</option>
            @for (account of accounts(); track account.id) {
              <option [value]="account.id">{{ account.currency }} {{ short(account.id) }}</option>
            }
          </select>
        </label>
        <label>
          Valor
          <input type="number" formControlName="amount" min="0.01" step="0.01" inputmode="decimal" />
        </label>
      </div>
      @if (error()) {
        <p class="alert error" role="alert">{{ error() }}</p>
      }
      <button type="submit" [disabled]="form.invalid || submitting()">
        {{ submitting() ? 'Depositando…' : 'Depositar' }}
      </button>
    </form>
  `,
})
export class DepositForm {
  private readonly api = inject(LedgerApi);

  readonly accounts = input.required<Account[]>();
  readonly deposited = output<Transfer>();

  protected readonly submitting = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly short = shortId;
  private idempotencyKey = newIdempotencyKey();

  protected readonly form = inject(NonNullableFormBuilder).group({
    accountId: ['', Validators.required],
    amount: [null as number | null, [Validators.required, Validators.min(0.01)]],
  });

  constructor() {
    this.form.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      if (!this.submitting()) {
        this.idempotencyKey = newIdempotencyKey();
      }
    });
  }

  protected submit(): void {
    const { accountId, amount } = this.form.getRawValue();
    const account = this.accounts().find((a) => a.id === accountId);
    if (this.form.invalid || !account || amount === null) {
      return;
    }
    this.submitting.set(true);
    this.error.set(null);
    this.api
      .deposit(accountId, amount, account.currency, this.idempotencyKey)
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: (transfer) => {
          this.deposited.emit(transfer);
          this.form.patchValue({ amount: null });
        },
        error: (err) => this.error.set(describeError(err)),
      });
  }
}
