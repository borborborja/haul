import { describe, expect, it } from 'vitest';
import { parseProduct, quickCatalog } from '../parseShopping';
import { catalogMatches } from '../productSearch';
import type { Categories, ShopItem } from '../../../types';

const categories: Categories = {
    drinks: { icon: '🥛', items: [{ ca: 'Llet', en: 'Milk', es: 'Leche' }, { ca: 'Cafè', en: 'Coffee', es: 'Café' }] },
    fruit: { icon: '🍏', items: [{ ca: 'Pomes', en: 'Apples', es: 'Manzanas' }] },
    other: { icon: '📦', items: [] },
};

describe('quick add', () => {
    it.each([
        ['• 2L de llet # sencera', 'llet', '2 L', 'sencera'],
        ['[ ] 1/2 kg of apples', 'apples', '1/2 kg'],
        ['Pomes 1,5kg', 'Pomes', '1,5 kg'],
        ['2 x arròs', 'arròs', '2'],
        ['1 l d’oli', 'oli', '1 l'],
        ['Pomes × 3', 'Pomes', '3'],
        ['2 packs de agua', 'agua', '2 packs'],
        ['7 Up', '7 Up'],
        ['3 en 1', '3 en 1'],
        ['Sal # gruixuda # bio', 'Sal', undefined, 'gruixuda # bio'],
    ])('parses %s', (input: string, name: string, quantity?: string, note?: string) => {
        expect(parseProduct(input)).toEqual({ name, quantity, note });
    });

    it('matches languages, accents and category hints without renaming custom products', () => {
        const { resolve } = quickCatalog(categories, [], [], 'ca', []);
        expect(resolve('cafe')).toMatchObject({ name: 'Cafè', category: 'drinks' });
        expect(resolve('leche')).toMatchObject({ name: 'Llet', category: 'drinks' });
        expect(resolve('Llet sense lactosa')).toMatchObject({ name: 'Llet sense lactosa', category: 'drinks' });
        expect(resolve('Safrà')).toMatchObject({ name: 'Safrà', category: 'other' });
    });

    it('reports repeated aliases, existing purchases, and re-adds checked items', () => {
        const current: ShopItem[] = [
            { id: 'one', name: 'Milk', checked: false, note: '', category: 'drinks' },
            { id: 'two', name: 'Manzanas', checked: true, note: '', category: 'fruit' },
        ];
        const { review, starters } = quickCatalog(categories, [], [], 'ca', current);
        const rows = review('Llet\r\n\n LEChE \n2 pomes\nCAFÉ\ncoffee');
        expect(rows).toHaveLength(5);
        expect(rows[0].active?.id).toBe('one');
        expect(rows[1].duplicate).toBe(true);
        expect(rows.filter(d => !d.active && !d.duplicate).map(d => d.name)).toEqual(['Pomes', 'Cafè']);
        expect(starters.some(d => d.name === 'Llet')).toBe(false);
    });

    it('respects disabled categories and products in every language', () => {
        const { starters, resolve } = quickCatalog(categories, ['fruit'], ['coffee'], 'ca', []);
        expect(starters.map(d => d.name)).toEqual(['Llet']);
        expect(resolve('Manzanas').category).toBe('other');
        expect(catalogMatches(categories, 'cafe', 'ca', [], ['coffee'], [])).toEqual([]);
    });
});
