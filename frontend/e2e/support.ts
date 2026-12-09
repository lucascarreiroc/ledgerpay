import { APIRequestContext, expect, Page, test as base } from '@playwright/test';
import { randomUUID } from 'node:crypto';

export interface TestUser {
  email: string;
  password: string;
  token: string;
}

/** Thin client for the public API, used to arrange test data quickly instead of clicking through the UI. */
export class Api {
  constructor(private readonly request: APIRequestContext) {}

  async createUser(prefix = 'e2e'): Promise<TestUser> {
    // Unique email per test: tests can run in parallel and against a database that already has data
    const email = `${prefix}-${randomUUID().slice(0, 8)}@example.com`;
    const password = 'e2e-password';
    expect((await this.request.post('/api/auth/register', { data: { email, password } })).ok()).toBe(true);
    const login = await this.request.post('/api/auth/login', { data: { email, password } });
    return { email, password, token: (await login.json()).accessToken };
  }

  async openAccount(user: TestUser, currency = 'BRL'): Promise<string> {
    const response = await this.request.post('/api/accounts', {
      data: { currency },
      headers: { Authorization: `Bearer ${user.token}` },
    });
    return (await response.json()).id;
  }

  async deposit(user: TestUser, accountId: string, amount: number, currency = 'BRL'): Promise<void> {
    const response = await this.request.post(`/api/accounts/${accountId}/deposits`, {
      data: { amount, currency },
      headers: { Authorization: `Bearer ${user.token}`, 'Idempotency-Key': randomUUID() },
    });
    expect(response.status()).toBe(201);
  }

  async balance(user: TestUser, accountId: string): Promise<number> {
    const response = await this.request.get(`/api/accounts/${accountId}`, {
      headers: { Authorization: `Bearer ${user.token}` },
    });
    return (await response.json()).balance;
  }
}

export const test = base.extend<{ api: Api }>({
  api: async ({ request }, use) => use(new Api(request)),
});

export { expect };

export async function loginThroughUi(page: Page, user: TestUser): Promise<void> {
  await page.goto('/login');
  await page.getByLabel('E-mail').fill(user.email);
  await page.getByLabel('Senha').fill(user.password);
  await page.getByRole('button', { name: 'Entrar' }).last().click();
  await expect(page.getByRole('heading', { name: 'Minhas contas' })).toBeVisible();
}

/** Formats like the app does (pt-BR), e.g. 1234.5 -> "R$ 1.234,50" with a non-breaking space. */
export function brl(value: number): RegExp {
  return money(value, 'BRL');
}

/** Matches a value as the app renders it in pt-BR, e.g. "US$ 9,00". */
export function money(value: number, currency: 'BRL' | 'USD' | 'EUR'): RegExp {
  const formatted = new Intl.NumberFormat('pt-BR', { style: 'currency', currency }).format(value);
  const escaped = formatted.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'); // "R$" contains a regex special char
  return new RegExp(escaped.replace(/\s/g, '\\s'));
}
