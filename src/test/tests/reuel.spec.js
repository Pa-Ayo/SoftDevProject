// tests/reuel.spec.js
// Playwright tests for the cases owned by Reuel.
// Browser-testable: TC-01..07, TC-14, TC-16, TC-17.
// NOT Playwright (see the steps in chat): TC-08, 09, 10, 11, 13.
//
// Selectors below are best guesses. If one fails, run
//   npx playwright codegen https://pa-ayo-demo.onrender.com/reports/new
// and replace the matching line with what codegen produces.

import { test, expect } from '@playwright/test';
import fs from 'fs';
import path from 'path';

// ---------- settings you may need to change ----------
const ADMIN_USER = process.env.ADMIN_USER || 'admin';
const ADMIN_PASS = process.env.ADMIN_PASS || '';
const CARD = '.card';                 // one report card on the home page
const NEWS_CARD = '.news-card';       // TODO: TC-07 found 0 of these. Inspect a news item on the
                                      // home page and put its real class name here.
const NEWS_PATH = '/';                // page where news cards appear
const ERR = '.error, .invalid-feedback, .text-danger, .alert-danger, [role="alert"]';
const FIXTURES = path.join(__dirname, '..', 'fixtures');

// ---------- helpers ----------
const form = (page) => ({
  title: page.getByLabel(/title/i),
  location: page.getByLabel(/location/i),
  description: page.getByLabel(/description/i),
  category: page.getByLabel(/category/i),
  photo: page.locator('input[type="file"]'),
  submit: page.getByRole('button', { name: /submit|report/i }),
});

async function fillReport(page, o = {}) {
  const f = form(page);
  await f.title.fill(o.title ?? `QA ${Date.now()}`);
  await f.location.fill(o.location ?? 'Main Street');
  await f.description.fill(o.description ?? 'Automated test report');
  await f.category.selectOption(o.category ?? 'SANITATION');
}

async function submitReport(page, o = {}) {
  await page.goto('/reports/new');
  await fillReport(page, o);
  if (o.file) await form(page).photo.setInputFiles(o.file);
  await form(page).submit.click();
  await page.waitForLoadState('load');
}

// Remove browser-side limits so the SERVER validation is what gets tested
async function stripClientLimits(page) {
  await page.evaluate(() => {
    document.querySelectorAll('[maxlength]').forEach((e) => e.removeAttribute('maxlength'));
    document.querySelectorAll('[required]').forEach((e) => e.removeAttribute('required'));
    document.querySelectorAll('form').forEach((f) => (f.noValidate = true));
  });
}

async function adminLogin(page, user = ADMIN_USER, pass = ADMIN_PASS) {
  await page.goto('/admin/login');
  await page.getByLabel(/username/i).fill(user);
  await page.locator('input[name="password"]').fill(pass);
  await page.getByRole('button', { name: /log ?in|sign ?in/i }).click();
  await page.waitForLoadState('load');
}

async function expectNotPublished(page, marker) {
  await page.goto('/');
  await expect(page.getByText(marker)).toHaveCount(0);
}

// =====================================================
// TC-01  Valid SANITATION report, no photo
// =====================================================
test('TC-01 valid report, no photo -> redirect to / and card shown first', async ({ page }) => {
  const title = `TC01 ${Date.now()}`;
  await submitReport(page, { title });
  await expect(page).toHaveURL(/\/$/);
  const first = page.locator(CARD).first();
  await expect(first).toContainText(title);
  await expect(first.locator('img').first()).toBeVisible(); // default placeholder
  // MANUAL: in Firestore check imageUrl=null, status=REPORTED, createdAt==updatedAt
});

// =====================================================
// TC-02  Empty fields / no category are blocked
// =====================================================
const emptyCases = [
  ['empty title', { title: '' }],
  ['empty location', { location: '' }],
  ['empty description', { description: '' }],
  ['unselected category', { category: '' }],
];
for (const [name, override] of emptyCases) {
  test(`TC-02 ${name} is blocked`, async ({ page }) => {
    await page.goto('/reports/new');
    await fillReport(page, override);
    await form(page).submit.click();
    await expect(page).toHaveURL(/\/reports\/new/);
    // Blocked either by the browser's built-in validation (:invalid fields)
    // or by a visible inline error message.
    const invalid = await page.locator(':invalid').count();
    const shown = await page
      .locator('.field-error:visible, .error:visible, .invalid-feedback:visible')
      .count();
    expect(invalid + shown).toBeGreaterThan(0);
    // MANUAL: Firestore document count unchanged
  });
}

// =====================================================
// TC-03  Whitespace-only / over-length rejected server-side
// =====================================================
const stamp = Date.now();
const longCases = [
  ['whitespace only', { title: '   ', location: '   ', description: '   ' }, null],
  ['101-char title', { title: `OVR${stamp}`.padEnd(101, 'x') }, `OVR${stamp}`],
  ['201-char location', { title: `OVRL${stamp}`, location: 'L'.repeat(201) }, `OVRL${stamp}`],
  ['1001-char description', { title: `OVRD${stamp}`, description: 'D'.repeat(1001) }, `OVRD${stamp}`],
];
for (const [name, override, marker] of longCases) {
  test(`TC-03 ${name} rejected`, async ({ page }) => {
    await page.goto('/reports/new');
    await stripClientLimits(page);
    await fillReport(page, override);
    await form(page).submit.click();
    await page.waitForLoadState('load');
    await expect(page).toHaveURL(/\/reports\/new/);   // must NOT redirect to /
    if (marker) await expectNotPublished(page, marker);
    // MANUAL: Firestore document count unchanged
  });
}

// =====================================================
// TC-04  Category filter
// =====================================================
test('TC-04 ROADWORKS filter shows only ROADWORKS', async ({ page }) => {
  await page.goto('/?category=ROADWORKS');
  const cards = page.locator(CARD);
  const n = await cards.count();
  expect(n).toBeGreaterThan(0);
  for (let i = 0; i < n; i++) await expect(cards.nth(i)).toContainText(/roadworks/i);
});

test('TC-04 invalid category falls back to All', async ({ page }) => {
  await page.goto('/');
  const all = await page.locator(CARD).count();
  const res = await page.goto('/?category=INVALID');
  expect(res.status()).toBeLessThan(400);
  expect(await page.locator(CARD).count()).toBe(all);
});

// =====================================================
// TC-05  Admin status flow REPORTED -> IN_PROGRESS -> RESOLVED
// =====================================================
test('TC-05 admin changes status and public badge matches', async ({ page }) => {
  test.skip(!ADMIN_PASS, 'Set ADMIN_PASS first');
  const title = `TC05 ${Date.now()}`;
  await submitReport(page, { title });

  await adminLogin(page);
  for (const status of ['IN_PROGRESS', 'RESOLVED']) {
    await page.goto('/admin/dashboard');
    const row = page.locator('tr, .card', { hasText: title }).first();
    await row.locator('select').selectOption(status);
    await row.getByRole('button', { name: /update|save|apply/i }).click();
    await page.waitForLoadState('load');

    await page.goto('/');
    const label = status.replace('_', '[ _]?');
    await expect(page.locator(CARD, { hasText: title }).first())
      .toContainText(new RegExp(label, 'i'));
  }
  // MANUAL: Firestore -> status + updatedAt changed, createdAt unchanged
});

// =====================================================
// TC-06  Admin protection
// =====================================================
test('TC-06 unauthenticated GET /admin/dashboard -> /admin/login', async ({ page }) => {
  await page.goto('/admin/dashboard');
  await expect(page).toHaveURL(/\/admin\/login/);
});

test('TC-06 unauthenticated POST /admin/updateStatus rejected', async ({ request }) => {
  const res = await request.post('/admin/updateStatus', {
    form: { id: 'fake-id', status: 'RESOLVED' },
    maxRedirects: 0,
  });
  expect([302, 401, 403]).toContain(res.status());
  if (res.status() === 302) expect(res.headers()['location']).toMatch(/login/);
});

test('TC-06 wrong password -> generic error, no session', async ({ page }) => {
  await adminLogin(page, ADMIN_USER, 'definitely-wrong-password');
  await expect(page).toHaveURL(/\/admin\/login/);
  await expect(page.locator(ERR).first()).toBeVisible();
  await expect(page.locator('body')).not.toContainText(/password is (wrong|incorrect)|user(name)? not found/i);
  await page.goto('/admin/dashboard');
  await expect(page).toHaveURL(/\/admin\/login/);
});

// =====================================================
// TC-07  (UI part) news cards and source links
// =====================================================
test('TC-07 at least 2 news cards with source link and thumbnail', async ({ page }) => {
  await page.goto(NEWS_PATH);
  const cards = page.locator(NEWS_CARD);
  expect(await cards.count()).toBeGreaterThanOrEqual(2);
  for (let i = 0; i < 2; i++) {
    await expect(cards.nth(i).locator('a[href^="http"]').first()).toBeVisible();
    await expect(cards.nth(i).locator('img').first()).toBeVisible();
  }
  // MANUAL: summary <= 300 chars (JUnit/Firestore check)
});

// =====================================================
// TC-14  XSS escaped, privacy notice, CSRF
// =====================================================
test('TC-14 script text is escaped, not executed', async ({ page }) => {
  let fired = false;
  page.on('dialog', async (d) => { fired = true; await d.dismiss(); });
  const payload = '<script>alert(1)</script>';
  await submitReport(page, { title: payload, description: payload });
  await page.goto('/');
  expect(fired).toBe(false);
  await expect(page.locator(CARD).first()).toContainText(payload); // shown as plain text
});

test('TC-14 privacy notice visible on the form', async ({ page }) => {
  await page.goto('/reports/new');
  // Matches common wordings of a privacy notice. If this still fails, open
  // /reports/new, read the notice wording, and put that wording here.
  await expect(
    page.getByText(/privacy|personal data|data protection|your information/i)
      .filter({ visible: true }).first()
  ).toBeVisible();
});

test('TC-14 POST without CSRF token rejected', async ({ request }) => {
  const res = await request.post('/reports', {
    form: { title: 'csrf test', location: 'x', description: 'y', category: 'SANITATION' },
    maxRedirects: 0,
  });
  expect(res.status()).toBeGreaterThanOrEqual(400);
  // If your form posts to a different URL, change '/reports' above.
});

// =====================================================
// TC-16  Photo upload
// =====================================================
test('TC-16a valid ~1 MB JPEG stored and shown', async ({ page }) => {
  const file = path.join(FIXTURES, 'photo-1mb.jpg');
  test.skip(!fs.existsSync(file), 'Put a real ~1 MB JPEG at fixtures/photo-1mb.jpg');
  const title = `TC16a ${Date.now()}`;
  await submitReport(page, { title, file });
  await expect(page).toHaveURL(/\/$/);
  const img = page.locator(CARD).first().locator('img').first();
  await expect(img).toBeVisible();
  await expect(img).not.toHaveAttribute('src', /placeholder/i);
});

test('TC-16b no photo -> placeholder', async ({ page }) => {
  await submitReport(page, { title: `TC16b ${Date.now()}` });
  await expect(page.locator(CARD).first().locator('img').first()).toHaveAttribute('src', /placeholder|default/i);
});

const badFiles = [
  ['.pdf', { name: 'test.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4 test') }],
  ['.exe', { name: 'test.exe', mimeType: 'application/octet-stream', buffer: Buffer.from('MZ fake exe') }],
  ['6 MB image', {
    name: 'big.jpg', mimeType: 'image/jpeg',
    buffer: Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(6 * 1024 * 1024)]),
  }],
];
for (const [name, file] of badFiles) {
  test(`TC-16c ${name} rejected with inline error`, async ({ page }) => {
    const title = `TC16c${Date.now()}`;
    await submitReport(page, { title, file });
    const landed = new URL(page.url()).pathname;       // where the app sent us
    await page.goto('/');
    const saved = await page.getByText(title).count();  // did the bad upload get published?
    expect.soft(saved, 'rejected upload must NOT create a report').toBe(0);
    // DEF-08: the app currently redirects to / instead of staying on the form
    expect(landed, 'should stay on /reports/new with an inline error').toMatch(/\/reports\/new/);
    // MANUAL: Firestore count unchanged
  });
}

// =====================================================
// TC-17  Password reset
// (b) and (c) need a real token link: set RESET_LINK, RESET_USER, EXPIRED_LINK
// =====================================================
test('TC-17a same generic notice for valid and unknown username', async ({ page }) => {
  const notice = async (username) => {
    await page.goto('/admin/forgot-password');           // change if the route differs
    await page.getByLabel(/username/i).fill(username);
    await page.getByRole('button', { name: /reset|send|submit/i }).click();
    await page.waitForLoadState('load');
    return (await page.locator('body').innerText()).trim();
  };
  const valid = await notice(ADMIN_USER);
  const unknown = await notice('no-such-user-xyz');
  expect(valid).toBe(unknown);
});

test('TC-17b valid reset link sets new password; TC-17c link cannot be reused', async ({ page }) => {
  const link = process.env.RESET_LINK;
  test.skip(!link, 'Set RESET_LINK (from the app log/Firestore) to run this');
  const newPass = 'NewPass#12345';
  await page.goto(link);
  const pw = page.locator('input[type="password"]');
  await pw.nth(0).fill(newPass);
  if ((await pw.count()) > 1) await pw.nth(1).fill(newPass);
  await page.getByRole('button', { name: /reset|save|change|submit/i }).click();
  await page.waitForLoadState('load');
  await adminLogin(page, process.env.RESET_USER || ADMIN_USER, newPass);
  await expect(page).toHaveURL(/\/admin\/dashboard/);
  // (c) reuse
  await page.goto(link);
  await expect(page.locator('body')).toContainText(/invalid|expired|used/i);
});

test('TC-17c expired token rejected', async ({ page }) => {
  const link = process.env.EXPIRED_LINK;
  test.skip(!link, 'Set EXPIRED_LINK (token older than 30 min) to run this');
  await page.goto(link);
  await expect(page.locator('body')).toContainText(/invalid|expired/i);
});