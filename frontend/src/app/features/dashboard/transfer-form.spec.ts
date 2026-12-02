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
});
