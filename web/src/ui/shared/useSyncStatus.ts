import { createContext, useSyncExternalStore } from 'react';
import { Capacitor } from '@capacitor/core';
import { actions } from '../../data/actions';
import { useShopStore } from '../../store/shopStore';
import { catalogOrigin } from '../../store/productActions';

export const SyncPanelContext = createContext<() => void>(() => {});
const listen = (change: () => void) => {
    window.addEventListener('online', change);
    window.addEventListener('offline', change);
    return () => {
        window.removeEventListener('online', change);
        window.removeEventListener('offline', change);
    };
};

export function useSyncStatus() {
    const online = useSyncExternalStore(listen, () => navigator.onLine);
    const sync = useShopStore(s => s.sync);
    const lang = useShopStore(s => s.lang);
    const a = actions(lang);
    const server = useShopStore(s => s.serverUrl);
    const available = !!server || Capacitor.getPlatform() === 'web';
    const error = useShopStore(s => s.catalogSyncError);
    const pending = useShopStore(s => {
        const list = s.lists.find(l => l.id === s.activeListId);
        if (!available || !s.sync.recordId && list?.autoSync === false) return 0;
        const origin = catalogOrigin(s);
        return s.deletedItemIds.length + s.items.filter(i => i.dirty || i.id.startsWith('local_')).length +
            s.catalogEntries.filter(e => e.listId === s.activeListId && e.origin === origin &&
                e.remoteListId === s.sync.recordId && e.revision > e.acknowledged).length +
            Number(!!list?.pendingEmoji || !!list?.pendingName);
    });
    const status = !available ? 'local' : !online ? 'offline' : error ? 'error' : sync.transport ?? (sync.recordId ? 'connecting' : 'local');
    const label = status === 'error' ? a.syncError : status === 'offline' ? a.offline :
        status === 'retrying' ? a.retrying : status === 'connecting' || pending ? a.connecting :
        status === 'live' ? a.synced : status === 'polling' ? a.polling : a.share;
    return { status, label, pending, sync, online, available, error };
}
