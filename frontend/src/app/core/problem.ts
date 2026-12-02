import { HttpErrorResponse } from '@angular/common/http';
import { Problem } from './models';

const MESSAGES: Record<string, string> = {
  'insufficient-funds': 'Saldo insuficiente para esta operação.',
  'currency-mismatch': 'As duas contas precisam ser da mesma moeda.',
  'account-not-found': 'Conta não encontrada.',
  'account-access-denied': 'Você não é o titular desta conta.',
  'idempotency-conflict': 'Esta operação já foi enviada com outros dados. Atualize a página e tente de novo.',
  'invalid-credentials': 'E-mail ou senha inválidos.',
  'email-already-registered': 'Este e-mail já está cadastrado.',
  'invalid-transfer': 'Transferência inválida.',
  'invalid-amount': 'Valor inválido.',
  'lock-timeout': 'A conta está ocupada no momento. Tente novamente.',
};

/** Turns any API error into a message the user can understand. */
export function describeError(error: unknown): string {
  if (!(error instanceof HttpErrorResponse)) {
    return 'Algo deu errado. Tente novamente.';
  }
  if (error.status === 0) {
    return 'Não foi possível conectar ao servidor.';
  }
  const problem = (error.error ?? {}) as Problem;
  if (problem.code === 'validation-error' && problem.errors) {
    return Object.entries(problem.errors)
      .map(([field, message]) => `${field}: ${message}`)
      .join(' · ');
  }
  if (problem.code && MESSAGES[problem.code]) {
    return MESSAGES[problem.code];
  }
  return problem.detail ?? 'Algo deu errado. Tente novamente.';
}
