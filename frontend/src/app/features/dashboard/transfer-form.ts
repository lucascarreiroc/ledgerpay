import { CurrencyPipe } from '@angular/common';
import { Component, computed, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { finalize } from 'rxjs';
import { newIdempotencyKey, shortId, UUID_PATTERN } from '../../core/idempotency';
import { LedgerApi } from '../../core/ledger-api';
import { Account, Transfer } from '../../core/models';
import { describeError } from '../../core/problem';

/**
 * Transfer form with safe retries: the Idempotency-Key is kept while the user resubmits the same data
 * (e.g. after a timeout), so the server never executes it twice. Editing any field creates a new key.
 */
@Component({
  selector: 'app-transfer-form',
  imports: [ReactiveFormsModule, CurrencyPipe],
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

      @if (error()) {
        <p class="alert error" role="alert">{{ error() }}</p>
      }
      @if (lastTransfer(); as t) {
        <p class="alert success" role="status">
          Transferência de {{ t.amount | currency: t.currency }} realizada.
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
  readonly transferred = output<Transfer>();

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
  protected readonly currency = computed(
    () => this.accounts().find((a) => a.id === this.sourceId())?.currency ?? null,
  );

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
        { sourceAccountId, destinationAccountId, amount, currency, description: description || undefined },
        this.idempotencyKey,
      )
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: (transfer) => {
          this.lastTransfer.set(transfer);
          this.transferred.emit(transfer);
          this.form.patchValue({ amount: null, description: '' }); // also rotates the key
        },
        error: (err) => this.error.set(describeError(err)),
      });
  }
}
