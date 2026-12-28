// Focused account + list-sync actions for the mobile Settings screen.
// Adapted from SettingsModal so the new full-screen settings can create/join
// shared lists and claim/login accounts without depending on that modal.
import { useRef, useState } from 'react';
import { localId } from '../../lib/localId';
import { actions } from '../../data/actions';
import { pb, ensureGuestSession } from '../../lib/pocketbase';
import { useShopStore } from '../../store/shopStore';
import { captureConnectionScope, disconnectList, finishListConnection, invitationCode, isConnectionCurrent, openInvitation } from './listConnection';
import { isAccountSession } from '../../utils/auth';

export function useAccountSync() {
    const [busy, setBusy] = useState(false);
    const creating = useRef(false);
    const [error, setError] = useState('');
    const lang = useShopStore((s) => s.lang);

    const fileBase = () => (pb as any).baseURL || (pb as any).baseUrl || window.location.origin;
    const userAvatarUrl = (rec: any) => (rec?.avatar ? `${fileBase()}/api/files/users/${rec.id}/${rec.avatar}` : null);

    const syncAccountState = () => {
        const rec = pb.authStore.record as any;
        useShopStore.getState().setAuth({
            isLoggedIn: isAccountSession(pb.authStore),
            email: rec?.email ?? null,
            userId: rec?.id ?? null,
            username: rec?.display_name ?? null,
            avatarUrl: userAvatarUrl(rec),
            avatarColor: rec?.avatar_color ?? null,
        });
    };

    const saveUserAvatar = async (file: File) => {
        const id = pb.authStore.record?.id;
        if (!id) return;
        const fd = new FormData();
        fd.append('avatar', file);
        try {
            const rec = await pb.collection('users').update(id, fd);
            useShopStore.getState().setAuth({ avatarUrl: userAvatarUrl(rec) });
        } catch { /* upload failed */ }
    };

    const saveUserColor = async (color: string) => {
        const id = pb.authStore.record?.id;
        useShopStore.getState().setAuth({ avatarColor: color });
        if (id && pb.authStore.isValid) {
            try { await pb.collection('users').update(id, { avatar_color: color }); } catch { /* best effort */ }
        }
    };

    const a = actions(lang);
    const join = async (input: string): Promise<boolean> => {
        const code = invitationCode(input, pb.baseURL);
        if (!code) { setError(a.invalidCode); return false; }
        if (!navigator.onLine) { setError(a.offline); return false; }
        const scope = captureConnectionScope();
        setBusy(true); setError('');
        try {
            if (!await ensureGuestSession()) throw new Error('Session unavailable');
            if (!isConnectionCurrent(scope)) return false;
            const rec = await scope.client.send<{ id: string; name: string }>('/api/shoplist/lists/join', { method: 'POST', body: { code } });
            return openInvitation(scope, rec.id, code, rec.name);
        } catch (error) {
            setError((error as { status?: number }).status === 404 ? a.codeNotFound : a.syncError);
            return false;
        } finally { setBusy(false); }
    };

    // Called only from the confirmation for this local list and account.
    const createShared = async () => {
        if (creating.current) return;
        if (!navigator.onLine) { setError(a.offline); return; }
        const scope = captureConnectionScope();
        const auth = useShopStore.getState().auth;
        if (scope.recordId || useShopStore.getState().sync.code) return;
        creating.current = true;
        setBusy(true); setError('');
        try {
            if (!pb.authStore.isValid) {
                if (auth.isLoggedIn || !await ensureGuestSession()) throw new Error('Session unavailable');
                syncAccountState();
            }
            if (!isConnectionCurrent(scope)) return;
            const user = scope.client.authStore.record?.id;
            if (auth.userId && user !== auth.userId) throw new Error('Session changed');
            const { listName } = useShopStore.getState();
            const rec = await scope.client.send<{ id: string; name: string; inviteCode: string }>('/api/shoplist/lists', { method: 'POST', body: { name: listName || 'Shopping list' } });
            if (!isConnectionCurrent(scope) || user !== scope.client.authStore.record?.id) return;
            if (!rec.id) throw new Error('Missing list id');
            useShopStore.getState().bindLocalCatalog(rec.id);
            finishListConnection(rec.id, rec.inviteCode, { items: [], listName: useShopStore.getState().listName }, scope, true);
        } catch {
            if (isConnectionCurrent(scope)) setError(a.activationFailed);
        } finally { creating.current = false; setBusy(false); }
    };

    const disconnect = () => {
        disconnectList();
    };

    const claim = async (email: string, password: string) => {
        const client = pb;
        setBusy(true); setError('');
        try {
            if (!client.authStore.isValid && !await ensureGuestSession()) throw new Error('Connection failed');
            if (pb !== client) return;
            const token = client.authStore.token;
            const res = await client.send<{ token: string; record: any }>('/api/shoplist/account/claim', { method: 'POST', body: { email, password } });
            if (pb !== client || client.authStore.token !== token) return;
            client.authStore.save(res.token, res.record);
            syncAccountState();
        } catch (e: any) {
            setError(e?.status === 409
                ? (lang === 'ca' ? 'Aquest correu ja té compte. Inicia sessió.' : 'Ese email ya tiene cuenta. Inicia sesión.')
                : (e?.response?.message || e?.message || (lang === 'ca' ? 'No s’ha pogut crear el compte' : 'No se pudo crear la cuenta')));
        } finally { setBusy(false); }
    };

    // Pull EVERY list this account is a member of into the local multi-list set,
    // so the same account shows the same lists on any device. Non-destructive:
    // merges by recordId, keeps existing local lists, then connects to one.
    const recoverLists = async (select = true): Promise<number> => {
        const client = pb;
        const token = client.authStore.token;
        const uid = pb.authStore.record?.id;
        if (!uid) return 0;
        const members = await pb.collection('list_members').getFullList({ filter: pb.filter('user = {:id}', { id: uid }), expand: 'list' });
        if (pb !== client || pb.authStore.token !== token) return 0;
        const server = members
            .map((m: any) => ({ recordId: m.expand?.list?.id as string, name: (m.expand?.list?.data?.listName ?? m.expand?.list?.name ?? null) as string | null, emoji: (m.expand?.list?.data?.emoji ?? '🛒') as string }))
            .filter((l) => !!l.recordId);
        if (!server.length) return 0;

        const st = useShopStore.getState();
        const known = new Map(st.lists.filter((l) => l.recordId).map((l) => [l.recordId as string, l.id] as const));
        const additions = server
            .filter((l) => !known.has(l.recordId))
            .map((l) => ({ id: `list_${localId()}`, name: l.name, emoji: l.emoji, code: null, recordId: l.recordId, isLocal: false }));
        if (additions.length) useShopStore.setState({ lists: [...st.lists, ...additions] });

        // Switch to a recovered list so it connects (unless already on one of them).
        const activeRecord = st.lists.find((l) => l.id === st.activeListId)?.recordId;
        if (select && (!activeRecord || !server.some((l) => l.recordId === activeRecord))) {
            const firstId = known.get(server[0].recordId) ?? additions[0]?.id;
            if (firstId) useShopStore.getState().switchList(firstId);
        }
        return server.length;
    };

    const login = async (email: string, password: string) => {
        if (!navigator.onLine) { setError(a.offline); return; }
        setBusy(true); setError('');
        try {
            await pb.collection('users').authWithPassword(email, password);
            syncAccountState();
            // Bring in all of the account's lists (same account → same lists everywhere).
            await recoverLists(false);
        } catch (e: any) {
            setError(e?.response?.message || e?.message || (lang === 'ca' ? 'No s’ha pogut iniciar sessió' : 'No se pudo iniciar sesión'));
        } finally { setBusy(false); }
    };

    const logout = async () => {
        pb.authStore.clear();
        disconnect();
        await ensureGuestSession();
        syncAccountState();
        useShopStore.getState().logout();
    };

    const saveUsername = async (name: string) => {
        const id = pb.authStore.record?.id;
        useShopStore.getState().setUsername(name);
        if (id && pb.authStore.isValid) {
            try { await pb.collection('users').update(id, { display_name: name }); } catch { /* best effort */ }
        }
    };

    return { busy, error, setError, join, createShared, disconnect, claim, login, logout, saveUsername, saveUserAvatar, saveUserColor, recoverLists };
}
