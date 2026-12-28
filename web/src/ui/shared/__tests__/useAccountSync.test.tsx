// @vitest-environment jsdom
import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useShopStore } from '../../../store/shopStore';
import { useAccountSync } from '../useAccountSync';

const mocks = vi.hoisted(() => ({ send: vi.fn(), finish: vi.fn(), bind: vi.fn() }));
vi.mock('../../../lib/pocketbase', () => ({ pb: { baseURL: 'https://a.example', authStore: { isValid: true }, send: mocks.send, collection: () => ({}) }, ensureGuestSession: vi.fn(), normalizeServerUrl: (url: string) => url.replace(/\/+$/, '') }));
vi.mock('../../../lib/itemWriteQueue', () => ({ enqueueItemUpdate: vi.fn(), enqueueItemDelete: vi.fn(), itemQueue: { clear: vi.fn() } }));
vi.mock('../listConnection', async (original) => ({ ...await original<typeof import('../listConnection')>(), finishListConnection: mocks.finish }));
beforeEach(() => {
    vi.clearAllMocks();
    useShopStore.setState(useShopStore.getInitialState(), true);
    useShopStore.setState({ bindLocalCatalog: mocks.bind, sync: { ...useShopStore.getState().sync, recordId: null, connected: false } });
    mocks.send.mockResolvedValue({ id: 'new_remote', inviteCode: 'INVITE' });
});
afterEach(cleanup);
describe('promoting a local list to a shared list', () => {
    it('binds local customizations before finishing the newly created connection', async () => {
        const { result } = renderHook(useAccountSync);
        await act(() => result.current.createShared());
        expect(mocks.bind).toHaveBeenCalledWith('new_remote');
        expect(mocks.finish).toHaveBeenCalled();
        expect(mocks.bind.mock.invocationCallOrder[0]).toBeLessThan(mocks.finish.mock.invocationCallOrder[0]);
    });
    it('refuses to create a second server copy of an already linked list', async () => {
        useShopStore.setState({ sync: { ...useShopStore.getState().sync, recordId: 'previous_remote' } });
        const { result } = renderHook(useAccountSync);
        await act(() => result.current.createShared());
        expect(mocks.send).not.toHaveBeenCalled();
        expect(mocks.bind).not.toHaveBeenCalled();
        expect(mocks.finish).not.toHaveBeenCalled();
    });
    it('coalesces repeated activation taps and keeps a failed list local', async () => {
        mocks.send.mockRejectedValueOnce(new Error('offline'));
        const { result } = renderHook(useAccountSync);
        await act(async () => { await Promise.all([result.current.createShared(), result.current.createShared()]); });
        expect(mocks.send).toHaveBeenCalledTimes(1);
        expect(mocks.bind).not.toHaveBeenCalled();
        expect(mocks.finish).not.toHaveBeenCalled();
        expect(result.current.error).toContain('La llista continua en aquest dispositiu');
        expect(result.current.busy).toBe(false);
    });
    it('ignores a delayed create response after changing the active list', async () => {
        let resolve!: (record: { id: string; inviteCode: string }) => void;
        mocks.send.mockReturnValue(new Promise((accept) => { resolve = accept; }));
        const { result } = renderHook(useAccountSync);
        let pending!: Promise<void>;
        act(() => { pending = result.current.createShared(); });
        act(() => { useShopStore.setState({ activeListId: 'other_list' }); });
        await act(async () => { resolve({ id: 'new_remote', inviteCode: 'INVITE' }); await pending; });
        expect(mocks.bind).not.toHaveBeenCalled();
        expect(mocks.finish).not.toHaveBeenCalled();
    });
});
