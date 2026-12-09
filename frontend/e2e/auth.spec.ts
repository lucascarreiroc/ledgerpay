import { randomUUID } from 'node:crypto';
import { Page } from '@playwright/test';
import { expect, loginThroughUi, test } from './support';

/** Rewrites the stored access token: expired (the app renews it before calling) or with a forged signature. */
async function spoilAccessToken(page: Page, how: 'expirado' | 'adulterado'): Promise<void> {
  await page.evaluate((how) => {
    const [header, payload] = sessionStorage.getItem('ledgerpay.token')!.split('.');
    const claims = JSON.parse(atob(payload.replace(/-/g, '+').replace(/_/g, '/')));
    if (how === 'expirado') {
      claims.exp = Math.floor(Date.now() / 1000) - 60;
    }
    const encoded = btoa(JSON.stringify(claims)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
    sessionStorage.setItem('ledgerpay.token', `${header}.${encoded}.assinatura-invalida`);
  }, how);
}

test.describe('Autenticação', () => {
  test('cria conta pela tela, sai e entra de novo', async ({ page }) => {
    const email = `novo-${randomUUID().slice(0, 8)}@example.com`;

    await page.goto('/');
    await expect(page).toHaveURL(/\/login$/); // rota protegida redireciona

    await page.getByRole('tab', { name: 'Criar conta' }).click();
    await page.getByLabel('E-mail').fill(email);
    await page.getByLabel('Senha').fill('senha-segura-123');
    await page.getByRole('button', { name: 'Criar conta e entrar' }).click();

    await expect(page.getByRole('heading', { name: 'Minhas contas' })).toBeVisible();
    await expect(page.getByText(email)).toBeVisible();

    await page.getByRole('button', { name: 'Sair' }).click();
    await expect(page).toHaveURL(/\/login$/);

    await loginThroughUi(page, { email, password: 'senha-segura-123', token: '' });
  });

  test('mostra erro com senha errada', async ({ page, api }) => {
    const user = await api.createUser();

    await page.goto('/login');
    await page.getByLabel('E-mail').fill(user.email);
    await page.getByLabel('Senha').fill('senha-errada');
    await page.getByRole('button', { name: 'Entrar' }).last().click();

    await expect(page.getByRole('alert')).toHaveText('E-mail ou senha inválidos.');
    await expect(page).toHaveURL(/\/login$/);
  });

  test('bloqueia tentativas seguidas de senha, mesmo quando a senha certa chega depois', async ({ page, api }) => {
    const user = await api.createUser(); // já usa 1 das 5 tentativas de login da conta

    await page.goto('/login');
    await page.getByLabel('E-mail').fill(user.email);
    const password = page.getByLabel('Senha');
    const submit = page.getByRole('button', { name: 'Entrar' }).last();
    for (let attempt = 1; attempt <= 4; attempt++) {
      await password.fill(`senha-errada-${attempt}`);
      const response = page.waitForResponse('**/api/auth/login');
      await submit.click();
      expect((await response).status()).toBe(401);
    }

    await password.fill(user.password);
    const blocked = page.waitForResponse('**/api/auth/login');
    await submit.click();
    expect((await blocked).status()).toBe(429);
    await expect(page.getByRole('alert')).toHaveText(
      /^Muitas tentativas seguidas\. Aguarde \d+ (segundos|minutos?) e tente de novo\.$/,
    );
    await expect(page).toHaveURL(/\/login$/);
  });

  test('não deixa cadastrar o mesmo e-mail duas vezes', async ({ page, api }) => {
    const user = await api.createUser();

    await page.goto('/login');
    await page.getByRole('tab', { name: 'Criar conta' }).click();
    await page.getByLabel('E-mail').fill(user.email);
    await page.getByLabel('Senha').fill('outra-senha-123');
    await page.getByRole('button', { name: 'Criar conta e entrar' }).click();

    await expect(page.getByRole('alert')).toHaveText('Este e-mail já está cadastrado.');
  });

  for (const how of ['expirado', 'adulterado'] as const) {
    test(`renova a sessão sozinho quando o access token está ${how}`, async ({ page, api }) => {
      const user = await api.createUser();
      await api.openAccount(user);
      await loginThroughUi(page, user);
      const refreshBefore = await page.evaluate(() => sessionStorage.getItem('ledgerpay.refresh'));
      await spoilAccessToken(page, how);

      const refreshed = page.waitForResponse('**/api/auth/refresh');
      await page.reload();

      expect((await refreshed).status()).toBe(200);
      await expect(page.getByRole('heading', { name: 'Minhas contas' })).toBeVisible();
      await expect(page.locator('.account:not(.new-account)')).toHaveCount(1);
      // The refresh token was rotated: the old one is single-use.
      const refreshAfter = await page.evaluate(() => sessionStorage.getItem('ledgerpay.refresh'));
      expect(refreshAfter).not.toBe(refreshBefore);
    });
  }

  test('sair revoga a sessão no servidor', async ({ page, api, request }) => {
    const user = await api.createUser();
    await loginThroughUi(page, user);
    const refreshToken = await page.evaluate(() => sessionStorage.getItem('ledgerpay.refresh'));

    const loggedOut = page.waitForResponse('**/api/auth/logout');
    await page.getByRole('button', { name: 'Sair' }).click();
    expect((await loggedOut).status()).toBe(204);
    await expect(page).toHaveURL(/\/login$/);

    const reuse = await request.post('/api/auth/refresh', { data: { refreshToken } });
    expect(reuse.status()).toBe(401);
    expect((await reuse.json()).code).toBe('invalid-refresh-token');
  });

  test('publica as chaves públicas (JWKS) pelo mesmo domínio', async ({ request }) => {
    const response = await request.get('/.well-known/jwks.json');
    expect(response.status()).toBe(200);
    const { keys } = await response.json();
    expect(keys.length).toBeGreaterThan(0);
    for (const key of keys) {
      expect(key).toMatchObject({ kty: 'RSA', alg: 'RS256', use: 'sig' });
      expect(key.d).toBeUndefined();
    }
  });
});
