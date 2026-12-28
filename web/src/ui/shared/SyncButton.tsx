import { useContext } from 'react';
import { CloudCheck, CloudOff, RefreshCw, Share2, TriangleAlert } from 'lucide-react';
import { useSyncStatus, SyncPanelContext } from './useSyncStatus';
import { useShopStore } from '../../store/shopStore';
import { actions } from '../../data/actions';
import { startsOnServer } from '../../hooks/useAutoSync';

/** Before the first edit, the hosted app can still stay entirely local. */
export function ListStorageHint({ starter = false }: { starter?: boolean }) {
    const automatic = useShopStore(startsOnServer);
    const a = actions(useShopStore(s => s.lang));
    const keepLocal = () => useShopStore.setState(s => {
        if (!startsOnServer(s) || s.items.length || s.listName) return s;
        return { lists: s.lists.map(l => l.id === s.activeListId ? { ...l, autoSync: false } : l) };
    });
    if (!automatic) return <p className="haul-help" role="status">{starter ? a.localList : a.localHint}</p>;
    return <div className="haul-first-list">
        <p className="haul-help">{a.firstListHint}</p>
        <button type="button" className="haul-btn haul-btn-quiet" onClick={keepLocal}>{a.stayLocal}</button>
    </div>;
}

export default function SyncButton({ compact = false }: { compact?: boolean }) {
    const { label, status, pending } = useSyncStatus();
    const open = useContext(SyncPanelContext);
    const a = actions(useShopStore(s => s.lang));
    const Icon = status === 'offline' ? CloudOff : status === 'error' ? TriangleAlert :
        pending || status === 'retrying' || status === 'connecting' ? RefreshCw : status === 'live' ? CloudCheck : Share2;
    const description = [a.syncTitle, label, ...(pending ? [a.pending.replace('{n}', String(pending))] : [])].join(' · ');
    return <button type="button" className={`haul-sync-btn ${compact ? 'is-compact' : ''}`} data-status={status}
        aria-label={description} title={a.syncTitle} onClick={() => open()}>
        <Icon size={17} aria-hidden="true" /><span>{label}</span>{pending > 0 && <b>{pending}</b>}
    </button>;
}
