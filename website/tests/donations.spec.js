import { test, expect } from '@playwright/test';
import { donationWallets } from '../src/content.js';

test('shared donation link opens at the wallets and includes Ko-fi', async ({ page }) => {
  await page.goto('./#donate');
  const section = page.getByRole('region', { name: 'Support PGRazor' });
  await expect(section.getByRole('heading', { name: 'Support PGRazor' })).toBeInViewport();
  await expect(section.getByRole('link', { name: 'Support on Ko-fi' }))
    .toHaveAttribute('href', 'https://ko-fi.com/pgrazor');
  await expect(section.getByRole('radio', { name: 'SOL' })).toBeChecked();
  await expect(section.getByRole('radio')).toHaveCount(4);
});

test('wallet text, QR payload and copied address match for each network', async ({ page }) => {
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: async (text) => { window.copied = text; } },
    });
  });
  await page.goto('./#donate');
  await page.addScriptTag({ path: 'node_modules/jsqr/dist/jsQR.js' });
  const section = page.locator('#donate');
  expect(new Set(donationWallets.map(w => w.address)).size).toBe(4);
  for (const { asset, address, network } of donationWallets) {
    await section.getByText(asset, { exact: true }).click();
    await expect(section.getByRole('radio', { name: asset })).toBeChecked();
    await expect(section.getByText(`${asset} on ${network}`, { exact: true })).toBeVisible();
    await expect(section.locator('code')).toHaveText(address);
    const qr = section.getByRole('img', { name: `${asset} address on ${network}` });
    const payload = await qr.evaluate(async svg => {
      const image = new Image();
      const xml = new XMLSerializer().serializeToString(svg);
      image.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(xml);
      await image.decode();
      const canvas = document.createElement('canvas');
      canvas.width = image.width;
      canvas.height = image.height;
      const ctx = canvas.getContext('2d');
      ctx.drawImage(image, 0, 0);
      const pixels = ctx.getImageData(0, 0, canvas.width, canvas.height);
      return window.jsQR(pixels.data, pixels.width, pixels.height)?.data;
    });
    expect(payload).toBe(address);
    await section.getByRole('button', { name: `Copy ${asset} address` }).click();
    await expect(section.getByRole('status')).toHaveText(`${asset} address copied.`);
    expect(await page.evaluate(() => window.copied)).toBe(address);
  }
});

test('keyboard selection and copy fallback work on narrow screens', async ({ page }) => {
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'clipboard', { value: undefined });
  });
  await page.setViewportSize({ width: 320, height: 700 });
  await page.goto('./#donate');
  const section = page.locator('#donate');
  await section.getByRole('radio', { name: 'SOL' }).focus();
  await page.keyboard.press('ArrowRight');
  await expect(section.getByText('USDC on Ethereum (ERC-20)')).toBeVisible();
  await section.getByRole('button', { name: 'Copy USDC address' }).click();
  await expect(section.getByRole('status')).toContainText('copy it manually');
  await expect(section.locator('code')).toHaveCSS('user-select', 'all');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBeTruthy();
});

test('guide navigation leads to the homepage donation section', async ({ page }) => {
  await page.goto('./?guide=all');
  const toggle = page.getByRole('button', { name: 'Open menu' });
  if (await toggle.isVisible()) await toggle.click();
  const link = page.getByRole('navigation', { name: 'Primary' }).getByRole('link', { name: 'Donate' });
  await link.click();
  await expect(page.getByRole('heading', { name: 'Support PGRazor' })).toBeInViewport();
});

test('tablet navigation keeps the donation link and its neighbors on one line', async ({ page }) => {
  await page.goto('./');
  for (const width of [821, 881, 920]) {
    await page.setViewportSize({ width, height: 900 });
    const toggle = page.getByRole('button', { name: 'Open menu' });
    if (await toggle.isVisible()) await toggle.click();
    const links = page.locator('#primary-nav li a');
    await expect(links.last()).toHaveText('Donate');
    expect(await links.evaluateAll(items => items.every(a => a.getClientRects().length === 1))).toBe(true);
    await page.keyboard.press('Escape');
  }
});
