import { createContext, useSyncExternalStore } from 'react';
import { Capacitor } from '@capacitor/core';
import { actions } from '../../data/actions';
import { useShopStore } from '../../store/shopStore';
import { catalogOrigin } from '../../store/productActions';
import { startsOnServer } from '../../hooks/useAutoSync';

export const SyncPanelContext = createContext<(mode?: 'join') => void>(() => {});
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
    const list = useShopStore(s => s.lists.find(l => l.id === s.activeListId));
    const started = useShopStore(s => !!s.listName || s.items.length > 0);
    const automatic = useShopStore(startsOnServer);
    const local = !available || !sync.recordId && !sync.code && !(automatic && started);
    const localLabel = automatic ? a.automatic : a.localList;
    const linked = !local && !!sync.recordId && sync.recordId === list?.recordId;
    const denied = linked && !!sync.accessDenied;
    const error = useShopStore(s => linked && !denied ? s.catalogSyncError : null);
    const pending = useShopStore(s => {
        if (!linked || denied) return 0;
        const origin = catalogOrigin(s);
        return s.deletedItemIds.length + s.items.filter(i => i.dirty || i.id.startsWith('local_')).length +
            s.catalogEntries.filter(e => e.listId === s.activeListId && e.origin === origin &&
                e.remoteListId === s.sync.recordId && e.revision > e.acknowledged).length +
            Number(!!list?.pendingEmoji || !!list?.pendingName);
    });
    const status = local ? 'local' : !online ? 'offline' : denied || error ? 'error' : sync.transport ?? 'connecting';
    const label = status === 'error' ? a.syncError : status === 'offline' ? a.offline :
        status === 'retrying' ? a.retrying : status === 'connecting' || pending ? a.connecting :
        status === 'live' ? a.synced : status === 'polling' ? a.polling : a.share;
    const ready = linked && sync.connected && !!sync.lastSync && pending === 0 && (status === 'live' || status === 'polling');
    return { status, label, pending, sync, online, available, local, localLabel, linked, denied, ready, error };
}
