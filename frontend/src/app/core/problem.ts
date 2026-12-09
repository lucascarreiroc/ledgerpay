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
  'exchange-rate-changed': 'A cotação mudou enquanto você preenchia. Confira o novo valor e envie de novo.',
  'exchange-rate-unavailable': 'Não há cotação para converter entre essas moedas.',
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
  if (problem.code === 'rate-limit-exceeded') {
    return `Muitas tentativas seguidas. Aguarde ${waitTime(problem.retryAfterSeconds)} e tente de novo.`;
  }
  if (problem.code && MESSAGES[problem.code]) {
    return MESSAGES[problem.code];
  }
  return problem.detail ?? 'Algo deu errado. Tente novamente.';
}

function waitTime(seconds: number | undefined): string {
  if (!seconds || seconds < 1) {
    return 'um pouco';
  }
  if (seconds < 60) {
    return seconds === 1 ? '1 segundo' : `${seconds} segundos`;
  }
  const minutes = Math.ceil(seconds / 60);
  return minutes === 1 ? '1 minuto' : `${minutes} minutos`;
}
