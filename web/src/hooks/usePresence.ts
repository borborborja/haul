import { useEffect } from 'react';
import { useShopStore } from '../store/shopStore';
import { pb } from '../lib/pocketbase';
import type { PresenceUser } from '../types';

export function usePresence(ensureGuestAuth: () => Promise<void>) {
    const id = useShopStore(s => s.sync.recordId);
    const code = useShopStore(s => s.sync.code);
    const connected = useShopStore(s => s.sync.connected);
    const user = useShopStore(s => s.auth.userId);
    const setActiveUsers = useShopStore(s => s.setActiveUsers);

    useEffect(() => {
        setActiveUsers([]);
        if (!id || !connected || !user) return;
        const client = pb;
        const path = '/api/shoplist/lists/' + id + '/presence';
        let legacy = false;
        let running = false;
        let cancelled = false;
        let last = 0;
        const current = () => !cancelled && pb === client && useShopStore.getState().sync.recordId === id && pb.authStore.record?.id === user;
        const refresh = async () => {
            if (!current() || running || !navigator.onLine || document.hidden || Date.now() - last < 10000) return;
            running = true;
            try {
                let active: PresenceUser[] | undefined;
                if (!legacy) {
                    try {
                        active = await client.send<PresenceUser[]>(path, { method: 'POST' });
                    } catch (error) {
                        if (![404, 405].includes((error as { status: number }).status)) throw error;
                        legacy = true;
                    }
                }
                if (legacy && current()) {
                    if (code) await client.collection('users').update(user, {
                        current_list: code, last_active_at: new Date().toISOString(),
                    });
                    active = await client.send<PresenceUser[]>(path, { method: 'GET' });
                }
                if (!current() || !Array.isArray(active)) return;
                last = Date.now();
                setActiveUsers(active.filter(u => u.id !== user));
            } catch (error) {
                if (current() && (error as { status: number }).status === 401 && client.authStore.record?.account_type === 'guest') {
                    client.authStore.clear();
                    void ensureGuestAuth();
                }
            } finally { running = false; }
        };
        void refresh();
        const interval = setInterval(refresh, 40000);
        document.addEventListener('visibilitychange', refresh);
        window.addEventListener('online', refresh);
        return () => {
            cancelled = true;
            clearInterval(interval);
            document.removeEventListener('visibilitychange', refresh);
            window.removeEventListener('online', refresh);
        };
    }, [connected, id, code, user, setActiveUsers, ensureGuestAuth]);
}
