import { expect, loginThroughUi, test } from './support';

test('no celular as telas não têm rolagem horizontal', async ({ page, api }) => {
  const user = await api.createUser();
  const account = await api.openAccount(user);
  await api.deposit(user, account, 1234.56);

  const noHorizontalScroll = () =>
    page.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth);

  await page.goto('/login');
  expect(await noHorizontalScroll()).toBe(true);

  await loginThroughUi(page, user);
  expect(await noHorizontalScroll()).toBe(true);

  await page.locator('.account:not(.new-account)').first().getByRole('link', { name: 'Ver extrato →' }).click();
  await expect(page.locator('tbody tr')).toHaveCount(1);
  expect(await noHorizontalScroll()).toBe(true); // a tabela rola dentro do card, não a página
});
