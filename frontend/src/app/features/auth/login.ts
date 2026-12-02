import { Component, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { finalize } from 'rxjs';
import { AuthStore } from '../../core/auth-store';
import { describeError } from '../../core/problem';

type Mode = 'login' | 'register';

@Component({
  selector: 'app-login',
  imports: [ReactiveFormsModule],
  template: `
    <section class="auth">
      <div class="auth-intro">
        <span class="brand-mark">◆</span>
        <h1>LedgerPay</h1>
        <p>Transferências seguras, idempotentes e auditáveis por um razão de partidas dobradas.</p>
      </div>

      <form class="card auth-card" [formGroup]="form" (ngSubmit)="submit()">
        <div class="tabs" role="tablist">
          <button type="button" role="tab" [class.active]="mode() === 'login'" (click)="mode.set('login')">
            Entrar
          </button>
          <button type="button" role="tab" [class.active]="mode() === 'register'" (click)="mode.set('register')">
            Criar conta
          </button>
        </div>

        <label>
          E-mail
          <input type="email" formControlName="email" autocomplete="email" />
        </label>
        <label>
          Senha
          <input
            type="password"
            formControlName="password"
            [attr.autocomplete]="mode() === 'login' ? 'current-password' : 'new-password'"
          />
          @if (mode() === 'register') {
            <small class="hint">Mínimo de 8 caracteres.</small>
          }
        </label>

        @if (error()) {
          <p class="alert error" role="alert">{{ error() }}</p>
        }

        <button class="primary" type="submit" [disabled]="form.invalid || loading()">
          {{ loading() ? 'Aguarde…' : mode() === 'login' ? 'Entrar' : 'Criar conta e entrar' }}
        </button>
      </form>
    </section>
  `,
})
export class Login {
  private readonly auth = inject(AuthStore);
  private readonly router = inject(Router);

  protected readonly mode = signal<Mode>('login');
  protected readonly loading = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly form = inject(NonNullableFormBuilder).group({
    email: ['', [Validators.required, Validators.email]],
    password: ['', [Validators.required, Validators.minLength(8)]],
  });

  protected submit(): void {
    if (this.form.invalid) {
      return;
    }
    const { email, password } = this.form.getRawValue();
    const request =
      this.mode() === 'login' ? this.auth.login(email, password) : this.auth.register(email, password);

    this.loading.set(true);
    this.error.set(null);
    request.pipe(finalize(() => this.loading.set(false))).subscribe({
      next: () => void this.router.navigate(['/']),
      error: (err) => this.error.set(describeError(err)),
    });
  }
}
