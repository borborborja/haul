import { useEffect } from 'react';
import { pb } from '../lib/pocketbase';
import { refreshLists } from '../lib/listDirectory';
import { useShopStore } from '../store/shopStore';
import { startsOnServer } from './useAutoSync';

// Account recovery and removals share a snapshot. Device sessions also
// receive explicit removals, but never discover other lists automatically.
export function useAccountLists() {
    const server = useShopStore(s => s.serverUrl);
    const user = useShopStore(s => s.auth.userId);
    const account = useShopStore(s => s.auth.isLoggedIn);
    const hasShared = useShopStore(s => s.lists.some(l => !l.isLocal && l.recordId));
    const denied = useShopStore(s => s.sync.accessDenied);
    useEffect(() => {
        if (!user || (!account && !hasShared)) return;
        let running = false;
        let again = false;
        let cancelled = false;
        const client = pb;
        const current = () => !cancelled && client === pb && client.authStore.record?.id === user;
        const run = async () => {
            if (!current() || !navigator.onLine || document.hidden) return;
            if (running) { again = true; return; }
            running = true;
            try {
                const count = await refreshLists(false, current);
                const s = useShopStore.getState();
                if (count && current() && account && startsOnServer(s) && !s.items.length && !s.listName) {
                    const target = s.lists.find(l => l.recordId);
                    if (target) s.switchList(target.id);
                }
            } catch {
                /* No confirmed removals. Keep all saved lists for the next refresh. */
            } finally {
                running = false;
                if (again) { again = false; void run(); }
            }
        };
        void run();
        const onFocus = () => { void run(); };
        const timer = window.setInterval(onFocus, 60_000);
        window.addEventListener('online', onFocus);
        document.addEventListener('visibilitychange', onFocus);
        window.addEventListener('focus', onFocus);
        const unsub = client.collection('list_members').subscribe('*', onFocus, { filter: client.filter('user = {:id}', { id: user }) });
        void unsub.catch(() => { /* focus and polling remain available */ });
        return () => {
            cancelled = true;
            window.clearInterval(timer);
            window.removeEventListener('focus', onFocus);
            window.removeEventListener('online', onFocus);
            document.removeEventListener('visibilitychange', onFocus);
            void unsub.then(stop => stop()).catch(() => {});
        };
    }, [server, user, account, hasShared, denied]);
}
