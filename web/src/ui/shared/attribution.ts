import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import type { UIDict } from '../../data/i18n';

// Public links can use this browser preference without loading the signed-in store.
export const useProductLabels = create<{ showAddedBy: boolean; setShowAddedBy: (show: boolean) => void }>()(
    persist((set) => ({
        showAddedBy: true,
        setShowAddedBy: (showAddedBy) => set({ showAddedBy }),
    }), { name: 'haul-product-labels' }),
);

export function attribution(it: { checked?: boolean; checkedBy?: string; addedBy?: string }, t: UIDict, showAddedBy: boolean): string {
    if (it.checked && it.checkedBy && it.checkedBy !== 'Guest') return t.boughtByLabel.replace('{x}', it.checkedBy);
    if (showAddedBy && it.addedBy && it.addedBy !== 'Guest') return t.addedByLabel.replace('{x}', it.addedBy);
    return '';
}
