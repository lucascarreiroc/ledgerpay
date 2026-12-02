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
});
