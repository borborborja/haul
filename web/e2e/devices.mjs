// Run from web/ after npm run build. Every run creates a private loopback
// server and a disposable PocketBase data directory, never a production list.
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { once } from 'node:events';
import { mkdtemp, rm } from 'node:fs/promises';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { after, before, test } from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { chromium } from 'playwright';

const temp = await mkdtemp(join(tmpdir(), 'haul-devices-'));
let browser, backend, url;

before(async () => {
    const binary = join(temp, 'haul');
    execFileSync('go', ['build', '-o', binary, '.'], { cwd: '../backend' });
    const portFinder = createServer().listen(0, '127.0.0.1');
    await once(portFinder, 'listening');
    const address = '127.0.0.1:' + portFinder.address().port;
    portFinder.close();
    await once(portFinder, 'close');
    url = 'http://' + address;
    backend = spawn(binary, ['serve', '--http=' + address, '--dir=' + join(temp, 'data'), '--publicDir=' + resolve('dist')],
        { cwd: temp, env: { PATH: process.env.PATH, HOME: temp }, stdio: 'ignore' });
    for (let i = 0; i < 100; i++) {
        if ((await fetch(url + '/api/shoplist/health').catch(() => null))?.ok) break;
        assert.equal(backend.exitCode, null, 'test backend stopped');
        await delay(100);
    }
    browser = await chromium.launch({ executablePath: process.env.E2E_CHROMIUM || undefined });
});

after(async () => {
    await browser?.close();
    if (backend && backend.exitCode == null && backend.signalCode == null) {
        const done = once(backend, 'exit');
        backend.kill();
        await done;
    }
    await rm(temp, { recursive: true, force: true });
});

async function device(t, { width = 393, locale = 'ca-ES', pwa = false, beforeOpen, path = '/' } = {}) {
    const context = await browser.newContext({
        locale, viewport: { width, height: 800 }, colorScheme: width < 375 ? 'dark' : 'light',
        serviceWorkers: pwa ? 'allow' : 'block',
    });
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', e => errors.push(e.message));
    page.setDefaultTimeout(9000);
    t.after(async () => {
        await context.close();
        assert.deepEqual(errors, []);
    });
    if (beforeOpen) await beforeOpen(page);
    await page.goto(url + path, { waitUntil: 'domcontentloaded' });
    await page.locator('.haul-quick input').waitFor();
    await page.waitForFunction(() => JSON.parse(localStorage['shoplist-storage']).state.quantityCapabilities[location.origin]);
    return page;
}

const item = (page, name) => page.locator('.haul-item').filter({ has: page.locator('.haul-item-name', { hasText: name }) });
const stored = page => page.evaluate(() => JSON.parse(localStorage['shoplist-storage']).state);
const close = async page => {
    await page.locator('.haul-dialog-heading button').click();
    await page.locator('.haul-dialog').waitFor({ state: 'hidden' });
};
async function add(page, text) {
    const field = page.locator('.haul-quick input');
    await field.fill(text);
    await field.press('Enter');
    await page.waitForFunction(() => document.querySelector('.haul-quick input').value === '');
}
async function synced(page) {
    await page.locator('.haul-sync-btn[data-status=live]:not(:has(b))').waitFor();
}
async function invite(page) {
    await synced(page);
    await page.locator('.haul-sync-btn').click();
    const code = (await page.locator('.haul-code code').textContent()).replace(/ /g, '');
    assert.match(code, /^[A-Z0-9]{10}$/);
    await page.locator('.haul-handoff button').filter({ hasText: 'QR' }).click();
    await page.locator('.haul-code-panel figure svg[width="188"]').waitFor();
    await close(page);
    return code;
}
async function joinList(page, code) {
    await page.locator('.haul-sync-btn').click();
    await page.locator('.haul-join input').fill(code);
    await page.locator('.haul-join [type=submit]').click();
    await page.locator('.haul-dialog').waitFor({ state: 'hidden' });
    await synced(page);
}
async function editNote(page, name, note) {
    await item(page, name).locator('.haul-icon').first().click();
    await page.locator('.haul-dialog textarea').fill(note);
    await page.locator('.haul-dialog button[type=submit]').click();
    await page.locator('.haul-dialog').waitFor({ state: 'hidden' });
}

test('two devices, independent lists, SSE, PWA restart offline and per-field merge', async t => {
    const reads = [];
    const a = await device(t, { width: 1300, beforeOpen: p => p.on('request', r => {
        if (r.url().includes('/sync')) reads.push(r.url());
    }) });
    const b = await device(t, { width: 360, locale: 'es-ES', pwa: true });
    await b.evaluate(() => navigator.serviceWorker.ready.then(() => true));
    await add(a, '2 L de llet # sencera');
    await add(a, 'Pa');
    const code = await invite(a);
    await add(b, 'Lista privada');
    await synced(b);
    const original = (await stored(b)).activeListId;
    await joinList(b, code.slice(0, 5).toLowerCase() + '-' + code.slice(5));
    await item(b, 'Llet').waitFor();
    assert.equal(await item(b, 'Lista privada').count(), 0);
    assert.equal((await stored(b)).listCaches[original].items[0].name, 'Lista privada');
    assert.equal(await item(a, 'Lista privada').count(), 0);
    await add(b, '12 huevos');
    await item(a, 'Huevos').waitFor();
    assert.equal(await item(a, 'Huevos').locator('.haul-quantity').innerText(), '12');
    await b.locator('.haul-modes button').last().click();
    await b.context().setOffline(true);
    await b.locator('.haul-sync-btn[data-status=offline]').waitFor();
    await item(b, 'Llet').getByRole('checkbox').click();
    await add(b, 'Piñones extra');
    await b.reload({ waitUntil: 'domcontentloaded' });
    await b.locator('.haul-sync-btn[data-status=offline]').waitFor();
    await item(b, 'Piñones extra').waitFor();
    const offline = b.locator('.haul-sync-btn[data-status=offline]');
    await offline.locator('b').waitFor();
    const pending = await offline.locator('b').innerText();
    assert.ok(Number(pending) >= 2);
    assert.ok((await offline.getAttribute('aria-label')).includes('Cambios pendientes · ' + pending));
    await editNote(a, 'Llet', 'sense lactosa');
    await add(a, 'Cafè');
    await synced(a);
    await b.context().setOffline(false);
    await synced(b);
    await item(b, 'Cafè').waitFor();
    await item(a, 'Piñones extra').waitFor();
    await a.waitForFunction(() => JSON.parse(localStorage['shoplist-storage']).state.items.some(i => i.name === 'Llet' && i.checked));
    for (const page of [a, b]) {
        const { items } = await stored(page);
        const milk = items.find(i => i.name === 'Llet');
        assert.equal(milk.quantity, '2 L');
        assert.equal(milk.note, 'sense lactosa');
        assert.equal(milk.checked, true);
        assert.equal(items.filter(i => i.name === 'Piñones extra').length, 1);
    }
    await add(a, 'Llet');
    await synced(a);
    await b.waitForFunction(() => JSON.parse(localStorage['shoplist-storage']).state.items.some(i => i.name === 'Llet' && !i.checked));
    const milk = (await stored(b)).items.filter(i => i.name === 'Llet');
    assert.equal(milk.length, 1);
    assert.equal(milk[0].quantity, '2 L');
    assert.equal(milk[0].note, 'sense lactosa');
    await a.locator('.haul-sync-btn').click();
    const delta = a.waitForResponse(r => r.url().includes('/sync?since='));
    await a.locator('.haul-sync-state button').click();
    assert.equal((await (await delta).json()).full, false);
    await close(a);
    assert.ok(reads.length > 1);
    await b.locator('.haul-title button').click();
    await b.locator('.haul-list-picker button[aria-current=page]').waitFor();
    await b.locator('.haul-list-picker button:has(strong)').first().click();
    await item(b, 'Lista privada').waitFor();
    assert.equal((await stored(b)).activeListId, original);
    assert.equal(await item(b, 'Pa').count(), 0);
});

test('pasting, review, duplicate aliases, undo, and explicit invite confirmation', async t => {
    const page = await device(t, { width: 320 });
    await page.locator('.haul-quick-field button').click();
    await page.locator('.haul-dialog textarea').fill('2 L de llet # sencera\nMilk\nPa\n3 pomes\nSafrà');
    assert.equal(await page.locator('.haul-review li').count(), 5);
    assert.equal(await page.locator('.haul-review select').count(), 4);
    assert.equal((await stored(page)).items.length, 0);
    await page.locator('.haul-paste-actions .haul-btn-primary').click();
    await item(page, 'Safrà').waitFor();
    const code = await invite(page);
    assert.equal((await stored(page)).items.length, 4);
    const second = await device(t, { locale: 'en-US', path: '/?c=' + code });
    assert.equal(await second.locator('.haul-join input').inputValue(), code);
    assert.equal((await stored(second)).items.length, 0);
    await second.locator('.haul-join [type=submit]').click();
    await item(second, 'Llet').waitFor();
    await synced(second);
    assert.equal(new URL(second.url()).search, '');
    await second.reload();
    await item(second, 'Pa').waitFor();
    assert.equal(await second.locator('.haul-dialog').count(), 0);
    await add(second, 'Salmon');
    await item(page, 'Salmon').waitFor();
    await second.locator('.haul-feedback button').first().click();
    await item(page, 'Salmon').waitFor({ state: 'hidden' });
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
});

test('REST remains usable with SSE blocked and failures never turn into empty snapshots', async t => {
    const page = await device(t, { beforeOpen: async p => p.route('**/api/realtime', r => r.abort()) });
    await add(page, 'Pomes');
    await page.locator('.haul-sync-btn[data-status=polling]:not(:has(b))').waitFor();
    await page.route('**/api/shoplist/lists/*/sync*', r => r.fulfill({ status: 403, json: { message: 'Access denied' } }));
    await page.locator('.haul-sync-btn').click();
    await page.locator('.haul-sync-state button').click();
    await page.locator('.haul-sync-btn[data-status=error]').waitFor();
    await close(page);
    assert.equal(await item(page, 'Pomes').count(), 1);
});

test('a paste of 100 new products reaches a second device with two batch writes', async t => {
    const a = await device(t);
    const b = await device(t, { width: 1240 });
    await add(a, 'Pa');
    await joinList(b, await invite(a));
    const writes = [];
    a.on('request', request => {
        const path = new URL(request.url()).pathname;
        if (path === '/api/batch' || /\/api\/collections\/(list_items|shopping_items)\/records/.test(path)) {
            writes.push(request.method() + ' ' + path);
        }
    });
    const text = Array.from({ length: 100 }, (_, n) => 'Producte de prova ' + String.fromCharCode(65 + n % 26, 65 + Math.floor(n / 26))).join('\n');
    await a.locator('.haul-quick-field button').click();
    await a.locator('.haul-dialog textarea').fill(text);
    assert.equal(await a.locator('.haul-feedback:visible').count(), 0, 'previous undo notice must not cover the confirm button');
    await a.locator('.haul-paste-actions .haul-btn-primary').click();
    await item(a, 'Producte de prova YA').waitFor();
    await synced(a);
    await b.waitForFunction(() => JSON.parse(localStorage['shoplist-storage']).state.items.length === 101);
    await b.reload();
    await synced(b);
    const state = await stored(b);
    assert.equal(state.items.filter(i => i.name.startsWith('Producte de prova')).length, 100);
    assert.equal(state.catalogEntries.filter(row => row.data.name?.startsWith('Producte de prova')).length, 100);
    assert.deepEqual(writes, ['POST /api/batch', 'POST /api/batch']);
});
