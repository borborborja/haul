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
    await page.locator('.haul-join-another').click();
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

test('the author preference survives reloads on mobile and desktop without losing attribution', async t => {
    for (const width of [360, 1280]) {
        const page = await device(t, { width });
        await page.locator('.haul-title button').click();
        await page.locator('.haul-list-picker .haul-btn-primary').click();
        await page.locator('.haul-dialog input').fill('Casa');
        await page.locator('.haul-dialog button[type=submit]').click();
        await add(page, 'Pa');
        await item(page, 'Pa').waitFor();
        // Seed an imported product without requiring an account or writing to a live list.
        await page.addInitScript(() => {
            if (sessionStorage.authorSeeded) return;
            const saved = JSON.parse(localStorage['shoplist-storage']);
            saved.state.items.find(row => row.name === 'Pa').addedBy = 'Anna';
            sessionStorage.authorSeeded = 'yes';
            localStorage['shoplist-storage'] = JSON.stringify(saved);
        });
        await page.reload({ waitUntil: 'domcontentloaded' });
        const author = item(page, 'Pa').getByText('Afegit per Anna', { exact: true });
        await author.waitFor();
        const button = name => page.getByRole('button', { name, exact: true });
        const toggle = async expected => {
            await button('Ajustos').click();
            await button('Altres').click();
            const preference = button('Mostra qui ha afegit cada producte');
            assert.equal(await preference.getAttribute('aria-pressed'), String(expected));
            await preference.click();
            assert.equal(await preference.getAttribute('aria-pressed'), String(!expected));
            await button('Tanca').click();
            await item(page, 'Pa').waitFor();
        };
        await toggle(true);
        assert.equal(await author.count(), 0);
        await page.reload({ waitUntil: 'domcontentloaded' });
        await item(page, 'Pa').waitFor();
        assert.equal(await author.count(), 0);
        assert.equal((await stored(page)).items.find(row => row.name === 'Pa').addedBy, 'Anna');
        await toggle(false);
        await author.waitFor();
    }
});

test('a guest can hide authors on a read-only link without sending an edit', async t => {
    const context = await browser.newContext({ locale: 'ca-ES', viewport: { width: 360, height: 800 } });
    t.after(() => context.close());
    const page = await context.newPage();
    page.setDefaultTimeout(9000);
    const requests = [];
    await page.route('**/api/shoplist/public/testlist**', route => {
        requests.push(route.request().method());
        return route.fulfill({ json: {
            list: { name: 'Fruita' }, mode: 'read', categories: [], items: [
                { id: 'm', category: 'fruit', name: 'Mango', checked: false, note: '', addedBy: 'Anna' },
                { id: 'p', category: 'fruit', name: 'Pera', checked: true, note: '', addedBy: 'Anna', checkedBy: 'Marc' },
            ],
        } });
    });
    await page.goto(url + '/s/testlist');
    const author = page.getByText('Afegit per Anna', { exact: true });
    const buyer = page.getByText('Comprat per Marc', { exact: true });
    await author.waitFor();
    await buyer.waitFor();
    const preference = page.getByRole('checkbox', { name: 'Mostra qui ha afegit cada producte' });
    await preference.uncheck();
    await author.waitFor({ state: 'hidden' });
    await page.reload();
    await buyer.waitFor();
    assert.equal(await author.count(), 0);
    assert.equal(await preference.isChecked(), false);
    await preference.check();
    await author.waitFor();
    assert.ok(requests.length >= 2 && requests.every(method => method === 'GET'));
});

test('REST remains usable with SSE blocked and failures never turn into empty snapshots', async t => {
    const page = await device(t, { beforeOpen: async p => p.route('**/api/realtime', r => r.abort()) });
    await add(page, 'Pomes');
    await page.locator('.haul-sync-btn[data-status=polling]:not(:has(b))').waitFor();
    await page.route('**/api/shoplist/lists/*/sync*', r => r.fulfill({ status: 403, json: { message: 'Access denied' } }));
    await page.locator('.haul-sync-btn').click();
    await page.locator('.haul-sync-state button').click();
    await page.locator('.haul-sync-btn[data-status=error]').waitFor();
    await page.getByRole('alert').filter({ hasText: 'no té accés' }).waitFor();
    assert.equal(await page.locator('.haul-code code').count(), 0);
    assert.equal(await page.getByRole('button', { name: 'Membres' }).isDisabled(), true);
    await page.getByRole('button', { name: 'Conserva una còpia local' }).click();
    await page.getByRole('dialog', { name: 'Conserva una còpia local' }).locator('.haul-btn-primary').click();
    await page.locator('.haul-sync-btn[data-status=local]').waitFor();
    await close(page);
    assert.equal(await item(page, 'Pomes').count(), 1);
    assert.equal((await stored(page)).sync.recordId, null);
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

test('the first hosted list explains automatic sync and can stay local before the first edit', async t => {
    let creates = 0;
    const page = await device(t, { width: 320, beforeOpen: async p => {
        p.on('request', r => { if (r.method() === 'POST' && r.url() === url + '/api/shoplist/lists') creates++; });
    } });
    const local = page.locator('.haul-sync-btn[data-status=local]');
    const hint = page.locator('.haul-storage-hint');
    await hint.getByText(/se sincronitzarà amb aquest servidor/).waitFor();
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth));
    await local.click();
    const dialog = page.getByRole('dialog');
    await dialog.getByText('Sincronització automàtica', { exact: true }).waitFor();
    await dialog.getByRole('button', { name: 'Desa-la només en aquest navegador' }).click();
    await dialog.getByText('Llista local', { exact: true }).waitFor();
    await close(page);
    await hint.getByText('Llista local').waitFor();
    await add(page, 'Cigrons');
    await page.reload();
    await item(page, 'Cigrons').waitFor();
    await local.click();
    await dialog.getByRole('button', { name: 'Activa la sincronització' }).waitFor();
    assert.equal((await stored(page)).lists[0].autoSync, false);
    assert.equal((await stored(page)).sync.recordId, null);
    assert.equal(creates, 0);
});

test('a local list needs confirmation even after login, reload and a network change', async t => {
    const page = await device(t, { width: 360 });
    const createRequests = [];
    page.on('request', request => {
        if (request.method() === 'POST' && request.url() === url + '/api/shoplist/lists') createRequests.push(request);
    });
    const button = name => page.getByRole('button', { name, exact: true });
    const settings = () => button('Ajustos').click();
    await page.locator('.haul-title button').click();
    await page.locator('.haul-list-picker .haul-btn-primary').click();
    await page.locator('.haul-dialog input').fill('Casa');
    await page.locator('.haul-dialog button[type=submit]').click();
    await add(page, '2 kg Arròs especial # Integral');
    await item(page, 'Arròs especial').waitFor();
    await settings();
    const sharing = page.locator('.haul-sharing-settings');
    await sharing.getByText('Llista local', { exact: true }).waitFor();
    for (const name of ['Enllaç públic', 'Membres']) assert.equal(await button(name).isDisabled(), true);
    await page.getByPlaceholder('Correu electrònic').fill('compra@example.test');
    await page.getByPlaceholder('Contrasenya').fill('local-checkout-test');
    await button('Crea compte').click();
    await button('Surt').waitFor();
    // Simulate an older client that left another list's connection behind.
    await page.evaluate(() => {
        const saved = JSON.parse(localStorage['shoplist-storage']);
        saved.state.sync.recordId = 'outdatedbinding';
        saved.state.sync.code = '0123456789';
        const active = saved.state.lists.find(list => list.id === saved.state.activeListId);
        active.recordId = 'outdatedbinding';
        active.isLocal = true;
        localStorage['shoplist-storage'] = JSON.stringify(saved);
    });
    await page.reload();
    await item(page, 'Arròs especial').waitFor();
    await page.context().setOffline(true);
    const local = page.locator('.haul-sync-btn[data-status=local]');
    await local.waitFor();
    assert.equal(await local.locator('b').count(), 0);
    await local.click();
    assert.equal(await button('Activa la sincronització').isDisabled(), true);
    assert.equal(await page.locator('.haul-join input').count(), 0);
    await page.context().setOffline(false);
    await button('Activa la sincronització').click();
    await page.locator('.haul-activation').getByText('compra@example.test').waitFor();
    await page.locator('.haul-activation').getByText(url).waitFor();
    await button('Cancel·la').click();
    assert.equal(createRequests.length, 0);
    assert.equal((await stored(page)).sync.recordId, null);

    // An unreachable server does not discard the list or implicitly retry.
    await page.route('**/api/shoplist/lists', route => route.fulfill({ status: 503, json: {} }), { times: 1 });
    const activate = async () => {
        await button('Activa la sincronització').click();
        await page.locator('.haul-activation button.haul-btn-primary').click();
    };
    await activate();
    await page.getByRole('alert').filter({ hasText: 'La llista continua en aquest dispositiu' }).waitFor();
    assert.equal((await stored(page)).items[0].name, 'Arròs especial');
    assert.equal((await stored(page)).sync.recordId, null);
    await activate();
    await page.locator('.haul-code code').waitFor();
    assert.equal(createRequests.length, 2);
    const code = (await page.locator('.haul-code code').textContent()).replace(/ /g, '');
    const state = await stored(page);
    const record = state.sync.recordId;
    assert.ok(record);
    assert.equal(state.items[0].quantity, '2 kg');
    assert.equal(state.items[0].note, 'Integral');

    await button('Enllaç públic').click();
    const dialog = page.getByRole('dialog', { name: 'Enllaç públic' });
    await dialog.locator('.haul-permission:enabled').first().waitFor();
    assert.equal(await dialog.locator('input').count(), 0, 'sync alone must not create a public link');
    let token;
    for (const [label, mode] of [['Només veure', 'read'], ['Marcar comprat', 'shop'], ['Editar-ho tot', 'plan']]) {
        const permission = dialog.locator('.haul-permission').filter({ hasText: label });
        await permission.click();
        await dialog.locator('.haul-permission[aria-pressed=true]').filter({ hasText: label }).waitFor();
        token = new URL(await dialog.locator('input').inputValue()).pathname.split('/').pop();
        const data = await (await fetch(url + '/api/shoplist/public/' + token)).json();
        assert.equal(data.mode, mode);
    }
    await dialog.getByRole('button', { name: 'Deixar de compartir' }).click();
    await dialog.locator('input').waitFor({ state: 'hidden' });
    assert.equal((await fetch(url + '/api/shoplist/public/' + token)).ok, false);
    await dialog.locator('.haul-dialog-heading button').click();
    await close(page);

    const other = await device(t, { width: 1240 });
    await joinList(other, code);
    await item(other, 'Arròs especial').waitFor();
    assert.equal((await stored(other)).sync.recordId, record);
    await other.locator('.haul-sync-btn').click();
    assert.equal(await other.getByRole('button', { name: 'Enllaç públic', exact: true }).isDisabled(), true);
    assert.equal(await other.getByRole('button', { name: 'Membres', exact: true }).isEnabled(), true);
    await close(other);

    await settings();
    const parentToken = await page.evaluate(() => history.state?.haulModalToken ?? null);
    await button('Desconnecta').click();
    await page.locator('.haul-dialog .haul-btn-primary').click();
    await sharing.getByText('Llista local', { exact: true }).waitFor();
    await page.waitForFunction(token => (history.state?.haulModalToken ?? null) === token, parentToken);
    await page.reload();
    await item(page, 'Arròs especial').waitFor();
    const detached = await stored(page);
    assert.equal(detached.sync.recordId, null);
    assert.notEqual(detached.items[0].id, state.items[0].id);
    assert.equal(detached.items[0].quantity, '2 kg');
    assert.equal(detached.items[0].note, 'Integral');
    assert.equal(createRequests.length, 2);
});

test('admin invitations distinguish missing, pending and accepted accounts and keep a copyable link', async t => {
    const owner = await device(t, { width: 320 });
    const recipient = await device(t);
    const email = 'membre@example.test';
    await recipient.getByRole('button', { name: 'Ajustos', exact: true }).click();
    await recipient.getByPlaceholder('Correu electrònic').fill(email);
    await recipient.getByPlaceholder('Contrasenya').fill('recipient-checkout-test');
    await recipient.getByRole('button', { name: 'Crea compte' }).click();
    await recipient.getByRole('button', { name: 'Surt' }).waitFor();

    await add(owner, 'Torrades');
    await synced(owner);
    await owner.locator('.haul-sync-btn').click();
    await owner.route('**/api/shoplist/lists/*/share', route => route.fulfill({ status: 503, json: {} }), { times: 1 });
    await owner.getByRole('button', { name: 'Enllaç públic' }).click();
    const links = owner.getByRole('dialog', { name: 'Enllaç públic' });
    await links.getByRole('alert').waitFor();
    assert.equal(await links.locator('.haul-permission:enabled').count(), 0);
    await links.getByRole('button', { name: 'Torna-ho a provar' }).click();
    await links.locator('.haul-permission:enabled').first().waitFor();
    await links.locator('.haul-dialog-heading button').click();

    await owner.getByRole('button', { name: 'Membres' }).click();
    const members = owner.getByRole('dialog', { name: 'Membres' });
    await members.locator('.haul-member-info').getByText('Tu', { exact: true }).waitFor();
    assert.doesNotMatch(await members.innerText(), /@guest\.invalid/);
    const submit = async (address, message) => {
        await members.locator('input[type=email]').fill(address);
        await members.locator('button[type=submit]').click();
        await members.getByRole('status').filter({ hasText: message }).waitFor();
    };
    await submit('desconegut@example.test', 'No hi ha cap compte');
    await submit(email, 'Invitació enviada');
    await recipient.reload();
    await recipient.getByRole('button', { name: 'Acceptar' }).click();
    await item(recipient, 'Torrades').waitFor();
    assert.equal((await stored(recipient)).sync.recordId, (await stored(owner)).sync.recordId);
    await submit(email, 'ja és membre');

    await owner.evaluate(() => Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true }));
    await members.getByRole('button', { name: "Copiar enllaç d'admin" }).click();
    await members.getByRole('status').filter({ hasText: 'Selecciona i copia' }).waitFor();
    const link = new URL(await members.locator('input[readonly]').inputValue());
    assert.equal(link.origin, url);
    assert.match(link.pathname, /^\/s\/[A-Za-z0-9_-]+$/);
    assert.equal(await members.evaluate(el => el.scrollWidth <= el.clientWidth), true);
});

test('a local 313-item list uploads with its custom suggestions without rate limit errors', async t => {
    const page = await device(t);
    const uploads = [];
    const failed = [];
    page.on('response', r => {
        if (!r.url().endsWith('/api/batch')) return;
        uploads.push(r.status());
        if (!r.ok()) failed.push(r.status());
    });
    await page.locator('.haul-title button').click();
    await page.locator('.haul-list-picker .haul-btn-primary').click();
    await page.locator('.haul-dialog input').fill('Rebost');
    await page.locator('.haul-dialog button[type=submit]').click();
    const names = Array.from({ length: 313 }, (_, n) =>
        'Producte del rebost ' + String.fromCharCode(65 + n % 26, 65 + Math.floor(n / 26)));
    for (let i = 0; i < names.length; i += 100) {
        await page.locator('.haul-quick-field button').click();
        await page.locator('.haul-dialog textarea').fill(names.slice(i, i + 100).join('\n'));
        await page.locator('.haul-paste-actions .haul-btn-primary').click();
        await item(page, names[i]).waitFor();
    }
    const local = page.locator('.haul-sync-btn[data-status=local]');
    assert.equal((await stored(page)).items.length, 313);
    assert.deepEqual(uploads, []);
    assert.equal(await local.locator('b').count(), 0);
    await local.click();
    await page.getByRole('button', { name: 'Activa la sincronització' }).click();
    await page.locator('.haul-activation .haul-btn-primary').click();
    await page.locator('.haul-code code').waitFor({ timeout: 35000 });
    assert.deepEqual(failed, []);
    const code = (await page.locator('.haul-code code').textContent()).replace(/ /g, '');
    const other = await device(t, { width: 1240 });
    await joinList(other, code);
    await item(other, names.at(-1)).waitFor();
    const state = await stored(other);
    assert.equal(state.items.length, 313);
    assert.deepEqual(state.items.map(i => i.name).sort(), names.toSorted());
    assert.equal(state.catalogEntries.filter(row => row.collection === 'list_items').length, 313);
});

const byButton = (page, name) => page.getByRole('button', { name, exact: true });
const listPicker = async page => {
    await page.locator('.haul-title button').click();
    await page.locator('.haul-list-picker').waitFor();
};
const openListAction = async (page, action, name) => {
    await listPicker(page);
    await byButton(page, action + ' · ' + name).click();
};
async function account(page, email, create) {
    await byButton(page, 'Ajustos').click();
    await page.getByPlaceholder('Correu electrònic').fill(email);
    await page.getByPlaceholder('Contrasenya').fill('multi-list-regression');
    await byButton(page, create ? 'Crea compte' : 'Entra').click();
    if (create) {
        await byButton(page, 'Surt').waitFor();
        await byButton(page, 'Tanca').click();
    } else {
        // First login activates the recovered list with its own UI state.
        await page.locator('.haul-quick input').waitFor();
    }
}
const waitRemoved = (page, recordId) => page.waitForFunction(id =>
    !JSON.parse(localStorage['shoplist-storage']).state.lists.some(l => l.recordId === id), recordId);
const waitClose = async page => {
    await page.locator('.haul-dialog').waitFor({ state: 'hidden' });
    await page.waitForFunction(() => !history.state?.haulModalToken);
};

test('list management edits an inactive emoji offline and removes the last local list without uploading it', async t => {
    const page = await device(t, { width: 320 });
    await page.locator('.haul-sync-btn[data-status=local]').click();
    await byButton(page.getByRole('dialog'), 'Desa-la només en aquest navegador').click();
    await close(page);
    await add(page, 'Pomes');
    const original = (await stored(page)).activeListId;
    await listPicker(page);
    await page.locator('.haul-list-picker .haul-btn-primary').click();
    await page.locator('.haul-dialog input').fill('Festa');
    await page.locator('.haul-dialog button[type=submit]').click();
    await waitClose(page);
    const second = (await stored(page)).activeListId;
    await page.context().setOffline(true);
    await openListAction(page, 'Edita la llista', 'La meva llista');
    await byButton(page, '🍞').click();
    assert.equal(await byButton(page, '🍞').getAttribute('aria-pressed'), 'true');
    assert.ok(await page.locator('.haul-dialog').evaluate(e => e.scrollWidth <= e.clientWidth));
    await byButton(page, 'Desa').click();
    await waitClose(page);
    const edited = await stored(page);
    assert.equal(edited.activeListId, second);
    assert.equal(edited.lists.find(l => l.id === original).emoji, '🍞');
    await openListAction(page, 'Elimina la llista', 'Festa');
    await page.getByText('Aquesta llista només és en aquest dispositiu.', { exact: false }).waitFor();
    assert.equal(await page.locator('.haul-list-removal input').count(), 0);
    await byButton(page, 'Elimina la llista').click();
    await waitClose(page);
    await item(page, 'Pomes').waitFor();
    assert.match(await page.locator('.haul-title').textContent(), /🍞/);
    await openListAction(page, 'Elimina la llista', 'La meva llista');
    await page.getByText('Es crearà una llista local buida.').waitFor();
    await byButton(page, 'Elimina la llista').click();
    await waitClose(page);
    await page.context().setOffline(false);
    await page.reload();
    await page.locator('.haul-quick input').waitFor();
    const empty = await stored(page);
    assert.equal(empty.lists.length, 1);
    assert.equal(empty.lists[0].autoSync, false);
    assert.notEqual(empty.activeListId, original);
    assert.equal(empty.items.length, 0);
    assert.deepEqual(empty.listCaches, {});
    assert.equal(empty.sync.recordId, null);
});

test('list management removes an account on two devices, preserves others, and only rejoins by choice', async t => {
    const owner = await device(t, { width: 1260 });
    const mirror = await device(t, { width: 360 });
    const editor = await device(t, { width: 320 });
    const email = 'llevar@example.test';
    await account(owner, email, true);
    await add(owner, 'Compra conjunta');
    const code = await invite(owner);
    const id = (await stored(owner)).sync.recordId;
    await joinList(editor, code);
    await account(mirror, email, false);
    await item(mirror, 'Compra conjunta').waitFor();
    await openListAction(owner, 'Edita la llista', 'La meva llista');
    await owner.locator('.haul-list-name input').fill('Compartida');
    await byButton(owner, '🍎').click();
    await byButton(owner, 'Desa').click();
    await waitClose(owner);
    for (const page of [mirror, editor]) {
        await page.locator('.haul-title').filter({ hasText: 'Compartida' }).waitFor();
        assert.match(await page.locator('.haul-title').textContent(), /🍎/);
    }
    await mirror.context().setOffline(true);
    await openListAction(owner, 'Elimina la llista', 'Compartida');
    await owner.getByText(/Els altres membres la continuaran veient/).waitFor();
    await owner.getByText(/passarà a ser el propietari/).waitFor();
    const all = owner.getByRole('checkbox', { name: 'Esborra per a tothom' });
    assert.equal(await all.isChecked(), false);
    await all.check();
    await owner.getByRole('alert').filter({ hasText: 'Tothom perdrà' }).waitFor();
    await all.uncheck();
    await byButton(owner, 'Treu-la del meu compte').click();
    await waitClose(owner);
    await waitRemoved(owner, id);
    await mirror.context().setOffline(false);
    await waitRemoved(mirror, id);
    await owner.reload();
    await owner.locator('.haul-quick input').waitFor();
    await byButton(owner, 'Ajustos').click();
    const recovered = owner.waitForResponse(r => r.url().endsWith('/api/shoplist/lists/mine'));
    await byButton(owner, 'Recuperar les meves llistes').click();
    const directory = await (await recovered).json();
    assert.ok(directory.removed.includes(id));
    await byButton(owner, 'Tanca').click();
    assert.equal((await stored(owner)).lists.some(l => l.recordId === id), false);
    await item(editor, 'Compra conjunta').waitFor();
    await add(editor, 'Encara compartida');
    await synced(editor);
    await joinList(owner, code);
    await item(owner, 'Encara compartida').waitFor();
    await mirror.evaluate(() => window.dispatchEvent(new Event('focus')));
    await mirror.waitForFunction(id => JSON.parse(localStorage['shoplist-storage']).state.lists.some(l => l.recordId === id), id);
    await openListAction(owner, 'Elimina la llista', 'Compartida');
    await all.check();
    await byButton(owner, 'Esborra per a tothom').click();
    await waitClose(owner);
    for (const page of [owner, editor, mirror]) {
        await page.evaluate(() => window.dispatchEvent(new Event('focus')));
        await waitRemoved(page, id);
        await page.reload();
        await page.locator('.haul-quick input').waitFor();
        assert.equal((await stored(page)).lists.some(l => l.recordId === id), false);
    }
});

test('list management preserves the copy through server errors and clears the destructive choice on retry', async t => {
    const page = await device(t, { width: 360 });
    await add(page, 'Llet fresca');
    await synced(page);
    const id = (await stored(page)).sync.recordId;
    await page.route('**/api/shoplist/lists/mine', route => route.fulfill({
        status: 200, contentType: 'text/html; charset=utf-8', body: '<!doctype html><html></html>',
    }));
    await openListAction(page, 'Elimina la llista', 'La meva llista');
    await page.getByRole('alert').filter({ hasText: '1.18' }).waitFor();
    assert.equal(await page.locator('.haul-list-confirm').count(), 0);
    await page.unroute('**/api/shoplist/lists/mine');
    await byButton(page, 'Torna-ho a provar').click();
    const all = page.getByRole('checkbox', { name: 'Esborra per a tothom' });
    await all.check();
    await page.route('**/api/shoplist/lists/*/remove', route => route.fulfill({ status: 503, json: {} }), { times: 1 });
    await byButton(page, 'Esborra per a tothom').click();
    await page.getByRole('alert').filter({ hasText: 'No s’ha pogut confirmar' }).waitFor();
    assert.equal((await stored(page)).sync.recordId, id);
    await byButton(page, 'Torna-ho a provar').click();
    await byButton(page, 'Surt de la llista').waitFor();
    assert.equal(await all.isChecked(), false);
    await byButton(page, 'Cancel·la').click();
    await waitClose(page);
    await item(page, 'Llet fresca').waitFor();
});
