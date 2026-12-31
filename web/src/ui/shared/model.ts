// Derives the prototypes' view-model from the Zustand engine.
// Pure-ish helpers so the mobile and desktop shells share identical logic.
import { useMemo } from 'react';
import { useShopStore } from '../../store/shopStore';
import { tt } from '../../data/i18n';
import type { ShopItem, Categories, Lang, LocalizedItem } from '../../types';
import { catColor } from '../theme';
import { catalogVisibilityKeys, normalizeProductName } from '../../lib/catalogSync';

// Catalog item names only carry es/ca/en; for other UI languages fall back to
// English text (the catalog content itself isn't translated to all 15 langs).
export const localized = (item: LocalizedItem | string, lang: Lang): string =>
    typeof item === 'string' ? item : ((item as any)[lang] || item.en || item.es || item.ca || '');

export const catLabel = (key: string, lang: Lang, names?: LocalizedItem): string => {
    if (names && (names as any)[lang]) return (names as any)[lang];
    const cats = tt(lang).cats as Record<string, string>;
    return cats[key] || (names && (names.en || names.es || names.ca)) || key.charAt(0).toUpperCase() + key.slice(1);
};

export interface Group {
    key: string;
    label: string;
    emoji: string;
    color: string;
    count: number;
    items: ShopItem[];
}

export const buildGroups = (items: ShopItem[], categories: Categories, lang: Lang): Group[] => {
    const order: string[] = [];
    const map: Record<string, ShopItem[]> = Object.create(null);
    items.forEach((it) => {
        if (!map[it.category]) { map[it.category] = []; order.push(it.category); }
        map[it.category].push(it);
    });
    return order.map((key) => ({
        key,
        label: catLabel(key, lang, categories[key]?.names),
        emoji: categories[key]?.icon || '🛒',
        color: catColor(key, categories[key]?.color),
        count: map[key].length,
        items: map[key],
    }));
};

export function useHaulModel() {
    const items = useShopStore((s) => s.items);
    const categories = useShopStore((s) => s.categories);
    const disabledProducts = useShopStore((s) => s.disabledProducts);
    const disabledCategories = useShopStore((s) => s.disabledCategories);
    const lang = useShopStore((s) => s.lang);
    const lists = useShopStore((s) => s.lists);
    const activeListId = useShopStore((s) => s.activeListId);
    const listCaches = useShopStore((s) => s.listCaches);

    const t = tt(lang);

    const appMode = useShopStore((s) => s.appMode);
    const planning = appMode === 'planning';

    // In the planner a bought (checked) item is "used" — it leaves the active
    // selection and shows under "previously used", just like clearCompleted's
    // predicate. In shopping mode checked items stay in the list (struck through).
    const inListAll = useMemo(() => items.filter((i) => i.inList !== false), [items]);
    const inList = useMemo(() => (planning ? inListAll.filter((i) => !i.checked) : inListAll), [inListAll, planning]);
    const recent = useMemo(() => items.filter((i) => i.inList === false || (planning && i.checked)), [items, planning]);
    const pending = useMemo(() => inList.filter((i) => !i.checked), [inList]);
    const inline = useShopStore(s => s.showCompletedInline);
    const groups = useMemo(() => buildGroups(inline ? inList : pending, categories, lang), [inline, inList, pending, categories, lang]);
    const completed = useMemo(() => (planning ? [] : inListAll.filter((i) => i.checked)), [inListAll, planning]);

    const total = inListAll.length;
    const done = useMemo(() => inListAll.filter((i) => i.checked).length, [inListAll]);
    const frac = total ? done / total : 0;

    // Catalog bands (category chips) + items for the active band. Categories the
    // list has hidden are dropped from the planner browse.
    const disabledCatSet = useMemo(() => new Set(disabledCategories), [disabledCategories]);
    const bands = useMemo(
        () => Object.keys(categories).filter((key) => !disabledCatSet.has(key)).map((key) => ({
            key,
            label: catLabel(key, lang, categories[key].names),
            emoji: categories[key].icon,
            color: catColor(key, categories[key].color),
        })),
        [categories, lang, disabledCatSet],
    );

    const currentNames = useMemo(
        () => new Set(pending.map((i) => normalizeProductName(i.name))),
        [pending],
    );

    const disabledSet = useMemo(() => new Set(disabledProducts), [disabledProducts]);
    const bandItems = (key: string) =>
        (categories[key]?.items || [])
            .filter((it) => !catalogVisibilityKeys(it).some((key) => disabledSet.has(key)))
            .map((it) => {
                const name = localized(it, lang);
                return { name, inList: currentNames.has(normalizeProductName(name)) };
            });

    // Multi-list summary for switchers.
    const listSummaries = useMemo(
        () => lists.map((l) => {
            const isActive = l.id === activeListId;
            const cacheItems = isActive ? inListAll : (listCaches[l.id]?.items?.filter((i) => i.inList !== false) ?? []);
            const d = cacheItems.filter((i) => i.checked).length;
            return {
                id: l.id,
                name: l.name,
                emoji: l.emoji,
                progress: `${d} / ${cacheItems.length}`,
                local: l.isLocal && !l.recordId && !l.code,
                active: isActive,
            };
        }),
        [lists, activeListId, listCaches, inListAll],
    );

    const isDisabled = (it: LocalizedItem | string) => catalogVisibilityKeys(it).some((key) => disabledSet.has(key));

    return { t, lang, categories, groups, recent, pending, completed, total, done, frac, bands, bandItems, listSummaries, isDisabled };
}
