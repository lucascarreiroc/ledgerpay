import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Account } from '../../core/models';
import { TransferForm } from './transfer-form';

const SOURCE: Account = {
  id: '11111111-1111-4111-8111-111111111111',
  currency: 'BRL',
  balance: 100,
  createdAt: '2026-01-01T00:00:00Z',
};
const DESTINATION = '22222222-2222-4222-8222-222222222222';

describe('TransferForm', () => {
  let fixture: ComponentFixture<TransferForm>;
  let component: TransferForm;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [TransferForm],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    fixture = TestBed.createComponent(TransferForm);
    fixture.componentRef.setInput('accounts', [SOURCE]);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => http.verify());

  function fill(amount = 10): void {
    component.form.setValue({ sourceAccountId: SOURCE.id, destinationAccountId: DESTINATION, amount, description: '' });
  }

  it('sends the transfer with the currency of the source account and an Idempotency-Key', () => {
    fill(10);
    component.submit();

    const req = http.expectOne('/api/transfers');
    expect(req.request.body).toEqual({
      sourceAccountId: SOURCE.id,
      destinationAccountId: DESTINATION,
      amount: 10,
      currency: 'BRL',
      description: undefined,
    });
    expect(req.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    req.flush({ id: 't-1', amount: 10, currency: 'BRL' });
  });

  it('reuses the same Idempotency-Key when retrying after a failure', () => {
    fill(10);
    component.submit();
    const first = http.expectOne('/api/transfers');
    const key = first.request.headers.get('Idempotency-Key');
    first.flush(null, { status: 504, statusText: 'Gateway Timeout' });

    component.submit();
    const retry = http.expectOne('/api/transfers');
    expect(retry.request.headers.get('Idempotency-Key')).toBe(key);
    retry.flush({ id: 't-1', amount: 10, currency: 'BRL' });
  });

  it('uses a new Idempotency-Key when the user changes the data', () => {
    fill(10);
    const before = component.idempotencyKey;
    fill(11);
    expect(component.idempotencyKey).not.toBe(before);
  });

  it('does not submit an invalid form', () => {
    component.submit();
    http.expectNone('/api/transfers');
  });

  describe('between currencies', () => {
    const OWN_USD: Account = {
      id: '33333333-3333-4333-8333-333333333333',
      currency: 'USD',
      balance: 0,
      createdAt: '2026-01-01T00:00:00Z',
    };
    const RATES = [
      { base: 'BRL' as const, quote: 'USD' as const, rate: 0.18, updatedAt: '2026-01-01T00:00:00Z' },
      { base: 'USD' as const, quote: 'BRL' as const, rate: 5.45, updatedAt: '2026-01-01T00:00:00Z' },
    ];

    beforeEach(() => {
      fixture.componentRef.setInput('accounts', [SOURCE, OWN_USD]);
      fixture.componentRef.setInput('rates', RATES);
    });

    function preview(): string | null {
      fixture.detectChanges();
      const el = fixture.nativeElement.querySelector('[data-testid="conversion"]') as HTMLElement | null;
      return el?.textContent?.replace(/\s+/g, ' ').trim() ?? null;
    }

    it('previews the converted amount for an own account in another currency', () => {
      component.form.setValue({ sourceAccountId: SOURCE.id, destinationAccountId: OWN_USD.id, amount: 50, description: '' });

      // Locale-independent: the app renders "US$ 9,00" in pt-BR, tests run in en-US.
      expect(preview()).toMatch(/^Chega ≈ .*9[.,]00 na conta de destino\./);
      expect(preview()).toContain('1 BRL = 0.18 USD');
    });

    it('sends the rate the user saw, so the server can refuse a different one', () => {
      component.form.setValue({ sourceAccountId: SOURCE.id, destinationAccountId: OWN_USD.id, amount: 50, description: '' });
      component.submit();

      const req = http.expectOne('/api/transfers');
      expect(req.request.body.expectedExchangeRate).toBe(0.18);
      req.flush({ id: 't', amount: 50, currency: 'BRL', destinationAmount: 9, destinationCurrency: 'USD', exchangeRate: 0.18 });
    });

    it('shows no preview and sends no rate within one currency', () => {
      fill(10);
      expect(preview()).toBeNull();
      component.submit();

      const req = http.expectOne('/api/transfers');
      expect(req.request.body).not.toHaveProperty('expectedExchangeRate');
      req.flush({ id: 't', amount: 10, currency: 'BRL' });
    });

    it('asks for fresh rates when the server says the rate changed', () => {
      let stale = 0;
      component.ratesStale.subscribe(() => stale++);
      component.form.setValue({ sourceAccountId: SOURCE.id, destinationAccountId: OWN_USD.id, amount: 50, description: '' });
      component.submit();

      http.expectOne('/api/transfers').flush(
        { code: 'exchange-rate-changed', currentRate: 0.17 },
        { status: 409, statusText: 'Conflict' },
      );

      expect(stale).toBe(1);
      fixture.detectChanges();
      expect(fixture.nativeElement.textContent).toContain('A cotação mudou');
    });
  });
});
