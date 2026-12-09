import { HttpErrorResponse } from '@angular/common/http';
import { describeError } from './problem';

describe('describeError', () => {
  it('translates known API error codes', () => {
    const error = new HttpErrorResponse({ status: 422, error: { code: 'insufficient-funds' } });
    expect(describeError(error)).toBe('Saldo insuficiente para esta operação.');
  });

  it('lists field errors for validation problems', () => {
    const error = new HttpErrorResponse({
      status: 400,
      error: { code: 'validation-error', errors: { amount: 'must be greater than 0' } },
    });
    expect(describeError(error)).toBe('amount: must be greater than 0');
  });

  it('reports connectivity failures', () => {
    expect(describeError(new HttpErrorResponse({ status: 0 }))).toBe('Não foi possível conectar ao servidor.');
  });

  it('falls back to the server detail for unknown codes', () => {
    const error = new HttpErrorResponse({ status: 500, error: { code: 'weird', detail: 'Boom' } });
    expect(describeError(error)).toBe('Boom');
  });

  describe('rate limiting', () => {
    const tooMany = (retryAfterSeconds?: number) =>
      new HttpErrorResponse({ status: 429, error: { code: 'rate-limit-exceeded', retryAfterSeconds } });

    it('tells how long to wait, in seconds', () => {
      expect(describeError(tooMany(20))).toBe('Muitas tentativas seguidas. Aguarde 20 segundos e tente de novo.');
      expect(describeError(tooMany(1))).toBe('Muitas tentativas seguidas. Aguarde 1 segundo e tente de novo.');
    });

    it('rounds longer waits up to minutes', () => {
      expect(describeError(tooMany(60))).toBe('Muitas tentativas seguidas. Aguarde 1 minuto e tente de novo.');
      expect(describeError(tooMany(150))).toBe('Muitas tentativas seguidas. Aguarde 3 minutos e tente de novo.');
    });

    it('still makes sense without a wait time', () => {
      expect(describeError(tooMany())).toBe('Muitas tentativas seguidas. Aguarde um pouco e tente de novo.');
    });
  });
});
