import { brl, expect, loginThroughUi, test } from './support';

/**
 * Cenário real: a transferência chega ao servidor e é executada, mas a resposta se perde na rede
 * (Wi-Fi caiu, timeout no proxy). O usuário vê um erro e clica de novo. Sem idempotência ele seria
 * cobrado duas vezes; com a mesma Idempotency-Key, o servidor devolve o resultado da primeira.
 */
test('resposta perdida na rede + novo clique não cobra duas vezes', async ({ page, api }) => {
  const sender = await api.createUser();
  const receiver = await api.createUser();
  const senderAccount = await api.openAccount(sender);
  const receiverAccount = await api.openAccount(receiver);
  await api.deposit(sender, senderAccount, 100);

  let attempts = 0;
  const keys: string[] = [];
  await page.route('**/api/transfers', async (route) => {
    attempts++;
    keys.push(route.request().headers()['idempotency-key']);
    if (attempts === 1) {
      await route.fetch(); // o servidor recebe e executa a transferência...
      await route.abort('timedout'); // ...mas o navegador nunca recebe a resposta
    } else {
      await route.continue();
    }
  });

  await loginThroughUi(page, sender);
  const transfer = page.locator('app-transfer-form');
  await transfer.getByLabel('De', { exact: true }).selectOption(senderAccount);
  await transfer.getByLabel('Para (ID da conta)').fill(receiverAccount);
  await transfer.getByRole('spinbutton', { name: /^Valor/ }).fill('30');

  await transfer.getByRole('button', { name: 'Transferir' }).click();
  await expect(transfer.getByRole('alert')).toHaveText('Não foi possível conectar ao servidor.');

  const retry = page.waitForResponse((r) => r.url().endsWith('/api/transfers'));
  await transfer.getByRole('button', { name: 'Transferir' }).click();
  const response = await retry;

  expect(keys[1]).toBe(keys[0]); // o front reenviou a mesma chave
  expect(response.status()).toBe(200); // 200 = repetição, não 201 = nova transferência
  expect(response.headers()['idempotent-replayed']).toBe('true');
  await expect(transfer.getByRole('status')).toContainText(brl(30));

  expect(await api.balance(sender, senderAccount)).toBe(70); // debitado uma única vez
  expect(await api.balance(receiver, receiverAccount)).toBe(30);
});
