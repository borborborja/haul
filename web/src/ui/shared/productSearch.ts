import type { Categories, Lang, LocalizedItem, ShopItem } from '../../types';
import { catalogVisibilityKeys, normalizeProductName, productNames } from '../../lib/catalogSync';

export const normalizeProductSearch = normalizeProductName;
export const productDisplayName = (item: LocalizedItem | string, lang: Lang) => typeof item === 'string' ? item : item[lang] || item.en || item.ca || item.es || '';

export function catalogMatches(categories: Categories, query: string, lang: Lang, disabledCategories: string[], disabledProducts: string[], items: ShopItem[]) {
    const q = normalizeProductSearch(query);
    if (!q) return [];
    const active = new Set(items.filter(item => item.inList !== false && !item.checked).map(item => normalizeProductSearch(item.name)));
    const hidden = new Set(disabledProducts);
    const results: { name: string; key: string; inList: boolean; score: number }[] = [];
    for (const [key, category] of Object.entries(categories)) {
        if (disabledCategories.includes(key)) continue;
        for (const item of category.items) {
            if (catalogVisibilityKeys(item).some(id => hidden.has(id))) continue;
            const names = productNames(item).map(normalizeProductSearch);
            if (!names.some(n => n.includes(q))) continue;
            const name = productDisplayName(item, lang);
            const display = normalizeProductSearch(name);
            const score = display === q ? 0 : names.includes(q) ? 1 : display.startsWith(q) ? 2 :
                names.some(n => n.startsWith(q)) ? 3 : display.includes(q) ? 4 : 5;
            results.push({ name, key, inList: names.some(n => active.has(n)), score });
        }
    }
    return results.sort((a, b) => a.score - b.score).slice(0, 30).map(({ name, key, inList }) => ({ name, key, inList }));
}
