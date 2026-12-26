import { useContext } from 'react';
import { CloudCheck, CloudOff, RefreshCw, Share2, TriangleAlert } from 'lucide-react';
import { useSyncStatus, SyncPanelContext } from './useSyncStatus';
import { useShopStore } from '../../store/shopStore';
import { actions } from '../../data/actions';

export default function SyncButton({ compact = false }: { compact?: boolean }) {
    const { label, status, pending } = useSyncStatus();
    const open = useContext(SyncPanelContext);
    const a = actions(useShopStore(s => s.lang));
    const Icon = status === 'offline' ? CloudOff : status === 'error' ? TriangleAlert :
        pending || status === 'retrying' || status === 'connecting' ? RefreshCw : status === 'live' ? CloudCheck : Share2;
    const description = [a.syncTitle, label, ...(pending ? [a.pending.replace('{n}', String(pending))] : [])].join(' · ');
    return <button type="button" className={`haul-sync-btn ${compact ? 'is-compact' : ''}`} data-status={status}
        aria-label={description} title={a.syncTitle} onClick={open}>
        <Icon size={17} aria-hidden="true" /><span>{label}</span>{pending > 0 && <b>{pending}</b>}
    </button>;
}
