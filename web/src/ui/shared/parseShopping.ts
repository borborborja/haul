import type { Categories, Lang, ProductDraft, ShopItem } from '../../types';
import { catalogVisibilityKeys, normalizeProductName as normalize, productNames } from '../../lib/catalogSync';
import { productDisplayName } from './productSearch';

export interface QuickDraft extends ProductDraft {
    active?: ShopItem;
    duplicate?: boolean;
}

const amount = String.raw`(\d+(?:[.,]\d+|/\d+)?)`;
const unit = '(kg|g|gr|mg|ml|cl|dl|l|lb|oz|uds?|u|pcs?|packs?|litres?|litros?|liters?|grams?|gramos?|quilos?|kilos?|paquets?|paquetes?|bottles?|ampolles?|botellas?)';
const prefix = new RegExp(`^${amount}\\s*(?:${unit}|[x×])?\\s+(.+)$`, 'i');
const suffix = new RegExp(`^(.+?)\\s+${amount}\\s*${unit}$`, 'i');

export function parseProduct(input: string) {
    const clean = input.trim().replace(/^(?:[-*•☐☑✓✔]|\[[ xX]?\])\s+/, '').replace(/\s+/g, ' ');
    const [text, ...notes] = clean.split(/\s+#\s*/);
    const note = notes.join(' # ').trim() || undefined;
    const before = text.match(prefix);
    const after = text.match(suffix);
    const times = text.match(/^(.+?)\s+[x×]\s*(\d+)$/i);
    let name = text;
    let quantity: string | undefined;
    if (before && !/^\d+\s+(?:up\b|in\s+\d|en\s+\d)/i.test(text)) {
        const [, count, unit, rest] = before;
        name = unit ? rest.replace(/^(?:(?:de|of)\s+|d['’])/i, '') : rest;
        quantity = unit ? count + ' ' + unit : count;
    } else if (after) {
        name = after[1];
        quantity = after[2] + ' ' + after[3];
    } else if (times) {
        name = times[1];
        quantity = times[2];
    }
    return { name: name.trim(), quantity, note };
}

export function quickCatalog(categories: Categories, disabledCategories: string[], disabledProducts: string[], lang: Lang, items: ShopItem[]) {
    const visible = Object.keys(categories).filter(key => !disabledCategories.includes(key));
    const active = new Map(items.filter(i => i.inList !== false && !i.checked).map(i => [normalize(i.name), i]));
    const all = new Map(items.map(i => [normalize(i.name), i]));
    const byName = new Map<string, { name: string; category: string; active?: ShopItem }>();
    const hidden = new Set(disabledProducts);
    for (const category of visible) {
        for (const item of categories[category].items) {
            if (catalogVisibilityKeys(item).some(k => hidden.has(k))) continue;
            const names = productNames(item).map(normalize).filter(Boolean);
            const value = { name: productDisplayName(item, lang), category, active: names.map(n => active.get(n)).find(Boolean) };
            for (const name of names) if (!byName.has(name)) byName.set(name, value);
        }
    }

    const resolve = (input: string): QuickDraft => {
        const parsed = parseProduct(input);
        const key = normalize(parsed.name);
        const match = byName.get(key);
        const previous = all.get(key);
        let category = match?.category || (previous && visible.includes(previous.category) ? previous.category : '');
        // "Whole milk" / "Llet sencera" keep the full name and use the most
        // specific recognized sequence of words as a category hint.
        const words = key.split(' ');
        for (let size = Math.min(4, words.length); size > 0 && !category; size--) {
            for (let start = 0; start + size <= words.length; start++) {
                const part = words.slice(start, start + size).join(' ');
                if (part.length < 2) continue;
                category = byName.get(part)?.category || '';
                if (category) break;
            }
        }
        if (!category) category = visible.includes('other') ? 'other' : visible[0] || '';
        return { ...parsed, name: match?.name || previous?.name || parsed.name, category, active: active.get(key) ?? match?.active };
    };
    const review = (input: string) => {
        const seen = new Set<string>();
        return input.split(/\r?\n/).map(s => s.trim()).filter(Boolean).map(line => {
            const draft = resolve(line);
            const key = normalize(draft.name);
            const duplicate = seen.has(key);
            seen.add(key);
            return { ...draft, duplicate };
        });
    };
    const basics = { milk: '🥛', bread: '🍞', eggs: '🥚', bananas: '🍌', tomatoes: '🍅', rice: '🍚', apples: '🍎', water: '💧', coffee: '☕', pasta: '🍝' };
    const starters = Object.entries(basics).flatMap(([key, icon]) => {
            const item = byName.get(key);
            return item && !item.active ? [{ ...item, icon }] : [];
        });
    return { resolve, review, starters: starters.length ? starters : [...new Set(byName.values())].filter(it => !it.active).slice(0, 8).map(it => ({ ...it, icon: categories[it.category].icon })) };
}
