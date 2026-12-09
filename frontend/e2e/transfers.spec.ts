import { brl, expect, loginThroughUi, money, test } from './support';

test.describe('Contas e transferências', () => {
  test('abre conta, deposita, transfere e confere o extrato', async ({ page, api }) => {
    const sender = await api.createUser('remetente');
    const receiver = await api.createUser('destinatario');
    const receiverAccount = await api.openAccount(receiver);

    await loginThroughUi(page, sender);

    // Abre a primeira conta pela interface
    await page.getByRole('button', { name: 'Abrir conta' }).click();
    const card = page.locator('.account:not(.new-account)').filter({ hasText: 'BRL' });
    await expect(card).toContainText(brl(0));

    // Depósito
    const deposit = page.locator('app-deposit-form');
    await deposit.getByLabel('Conta', { exact: true }).selectOption({ index: 1 });
    await deposit.getByLabel('Valor').fill('300');
    await deposit.getByRole('button', { name: 'Depositar' }).click();
    await expect(card).toContainText(brl(300));

    // Transferência
    const transfer = page.locator('app-transfer-form');
    await transfer.getByLabel('De', { exact: true }).selectOption({ index: 1 });
    await transfer.getByLabel('Para (ID da conta)').fill(receiverAccount);
    await transfer.getByRole('spinbutton', { name: /^Valor/ }).fill('120.50');
    await transfer.getByLabel('Descrição').fill('Teste E2E');
    await transfer.getByRole('button', { name: 'Transferir' }).click();

    await expect(transfer.getByRole('status')).toContainText(brl(120.5));
    await expect(card).toContainText(brl(179.5));
    expect(await api.balance(receiver, receiverAccount)).toBe(120.5);

    // Extrato: um crédito (depósito) e um débito (transferência), mais recente primeiro
    await card.getByRole('link', { name: 'Ver extrato →' }).click();
    const rows = page.locator('tbody tr');
    await expect(rows).toHaveCount(2);
    await expect(rows.nth(0)).toContainText('Débito');
    await expect(rows.nth(0)).toContainText(brl(179.5));
    await expect(rows.nth(1)).toContainText('Crédito');
    await expect(rows.nth(1)).toContainText(brl(300));
  });

  test('recusa transferência sem saldo e mantém o saldo intacto', async ({ page, api }) => {
    const sender = await api.createUser();
    const receiver = await api.createUser();
    const senderAccount = await api.openAccount(sender);
    const receiverAccount = await api.openAccount(receiver);
    await api.deposit(sender, senderAccount, 50);

    await loginThroughUi(page, sender);
    const transfer = page.locator('app-transfer-form');
    await transfer.getByLabel('De', { exact: true }).selectOption(senderAccount);
    await transfer.getByLabel('Para (ID da conta)').fill(receiverAccount);
    await transfer.getByRole('spinbutton', { name: /^Valor/ }).fill('50.01');
    await transfer.getByRole('button', { name: 'Transferir' }).click();

    await expect(transfer.getByRole('alert')).toHaveText('Saldo insuficiente para esta operação.');
    expect(await api.balance(sender, senderAccount)).toBe(50);
  });

  test('valida o ID da conta de destino antes de enviar', async ({ page, api }) => {
    const user = await api.createUser();
    const account = await api.openAccount(user);
    await api.deposit(user, account, 10);

    await loginThroughUi(page, user);
    const transfer = page.locator('app-transfer-form');
    await transfer.getByLabel('De', { exact: true }).selectOption(account);
    await transfer.getByLabel('Para (ID da conta)').fill('nao-e-um-id');
    await transfer.getByRole('spinbutton', { name: /^Valor/ }).fill('1');
    await transfer.getByLabel('Para (ID da conta)').blur();

    await expect(transfer.getByText('Informe um ID de conta válido.')).toBeVisible();
    await expect(transfer.getByRole('button', { name: 'Transferir' })).toBeDisabled();
  });

  test('converte entre moedas mostrando a prévia e a cotação', async ({ page, api }) => {
    const user = await api.createUser('cambio');
    const reais = await api.openAccount(user, 'BRL');
    const dolares = await api.openAccount(user, 'USD');
    await api.deposit(user, reais, 100);

    await loginThroughUi(page, user);
    await expect(page.getByRole('heading', { name: 'Câmbio' })).toBeVisible();

    const transfer = page.locator('app-transfer-form');
    await transfer.getByLabel('De', { exact: true }).selectOption(reais);
    await transfer.getByLabel('Para (ID da conta)').fill(dolares);
    await transfer.getByRole('spinbutton', { name: /^Valor/ }).fill('50');

    // Cotação semeada: 1 BRL = 0,18 USD
    const preview = transfer.getByTestId('conversion');
    await expect(preview).toContainText(money(9, 'USD'));
    await expect(preview).toContainText('1 BRL = 0,18 USD');

    await transfer.getByRole('button', { name: 'Transferir' }).click();
    await expect(transfer.getByRole('status')).toContainText(`Chegaram`);
    await expect(transfer.getByRole('status')).toContainText(money(9, 'USD'));

    expect(await api.balance(user, reais)).toBe(50);
    expect(await api.balance(user, dolares)).toBe(9);
    await expect(page.locator('.account:not(.new-account)').filter({ hasText: 'USD' })).toContainText(money(9, 'USD'));
  });
});
