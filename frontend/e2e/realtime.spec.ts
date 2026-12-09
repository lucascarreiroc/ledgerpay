import { brl, expect, loginThroughUi, test } from './support';

/**
 * Dois usuários em navegadores separados. Quando um transfere, o outro vê o saldo e a notificação
 * mudarem sem recarregar a página. Exercita o caminho completo: API -> outbox -> Kafka -> consumidor
 * -> Server-Sent Events -> Angular.
 */
test('quem recebe vê o dinheiro e a notificação chegarem em tempo real', async ({ browser, api }) => {
  const sender = await api.createUser('remetente');
  const receiver = await api.createUser('destinatario');
  const senderAccount = await api.openAccount(sender);
  const receiverAccount = await api.openAccount(receiver);
  await api.deposit(sender, senderAccount, 200);

  const receiverPage = await (await browser.newContext()).newPage();
  await loginThroughUi(receiverPage, receiver);
  await expect(receiverPage.locator('.bell .live.on')).toBeVisible(); // stream conectado
  await expect(receiverPage.locator('.account:not(.new-account)').first()).toContainText(brl(0));

  const senderPage = await (await browser.newContext()).newPage();
  await loginThroughUi(senderPage, sender);
  const transfer = senderPage.locator('app-transfer-form');
  await transfer.getByLabel('De', { exact: true }).selectOption(senderAccount);
  await transfer.getByLabel('Para (ID da conta)').fill(receiverAccount);
  await transfer.getByRole('spinbutton', { name: /^Valor/ }).fill('75');
  await transfer.getByRole('button', { name: 'Transferir' }).click();
  await expect(transfer.getByRole('status')).toBeVisible();

  // Nenhum reload na página de quem recebe
  await expect(receiverPage.locator('.account:not(.new-account)').first()).toContainText(brl(75));
  await expect(receiverPage.locator('.bell .count')).toHaveText('1');

  await receiverPage.getByRole('button', { name: /^Notificações/ }).click();
  await expect(receiverPage.locator('.dropdown .notification').first()).toContainText('Você recebeu');
  await expect(receiverPage.locator('.dropdown .notification').first()).toContainText(brl(75));
});
