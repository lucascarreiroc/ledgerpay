import { randomUUID } from 'node:crypto';
import { expect, loginThroughUi, test } from './support';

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
});
