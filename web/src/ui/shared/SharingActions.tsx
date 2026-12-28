import { useContext, useState } from 'react';
import { actions } from '../../data/actions';
import { tt } from '../../data/i18n';
import { useShopStore } from '../../store/shopStore';
import AccessibleDialog from './AccessibleDialog';
import { disconnectList } from './listConnection';
import MembersButton from './MembersButton';
import PublicShareButton from './PublicShareButton';
import SyncButton, { ListStorageHint } from './SyncButton';
import { SyncPanelContext, useSyncStatus } from './useSyncStatus';

export function SharingActions() {
    const { sync, ready, local, denied } = useSyncStatus();
    const a = actions(useShopStore(s => s.lang));
    const account = useShopStore(s => s.auth.userId);
    const server = useShopStore(s => s.serverUrl);
    const id = ready ? sync.recordId : null;
    return <div className="haul-sharing-actions" key={JSON.stringify([server, account, id])}>
        {denied && <p className="haul-help" role="alert">{a.accessLost}</p>}
        {!local && !ready && !denied && <p className="haul-help">{a.waitForSync}</p>}
        {ready && !sync.owner && <p className="haul-help">{a.ownerOnly}</p>}
        <PublicShareButton recordId={sync.owner ? id : null} />
        <MembersButton recordId={id} />
        {denied && <DisconnectButton />}
    </div>;
}

export default function SharingSettings() {
    const { available, local, localLabel, linked, denied } = useSyncStatus();
    const lang = useShopStore(s => s.lang);
    const name = useShopStore(s => s.listName);
    const t = tt(lang);
    const a = actions(lang);
    const show = useContext(SyncPanelContext);
    return <section className="haul-sharing-settings">
        <div className="haul-sharing-info">
            <strong>{name || t.myList}</strong>
            {local ? <>
                <span>{localLabel}</span>
                {available ? <ListStorageHint /> : <p className="haul-help">{a.serverNeeded}</p>}
                {available && <button className="haul-btn haul-btn-primary" onClick={() => show()}>{a.syncTitle}</button>}
            </> : <SyncButton />}
        </div>
        <div className="haul-sharing-controls">
            <SharingActions />
            {linked && !denied && <DisconnectButton />}
        </div>
    </section>;
}

function DisconnectButton() {
    const lang = useShopStore(s => s.lang);
    const name = useShopStore(s => s.listName);
    const target = useShopStore(s => JSON.stringify([s.serverUrl, s.auth.userId, s.activeListId, s.sync.recordId]));
    const [confirm, setConfirm] = useState('');
    const t = tt(lang);
    const a = actions(lang);
    const label = useShopStore(s => s.sync.accessDenied) ? a.keepCopy : t.disconnect;
    return <>
        <button type="button" className="haul-btn haul-btn-quiet" onClick={() => setConfirm(target)}>{label}</button>
        {confirm === target && <AccessibleDialog title={label} onClose={() => setConfirm('')}>
            <div className="haul-form">
                <strong>{name || t.myList}</strong>
                <p className="haul-help">{a.disconnectHint}</p>
                <div className="haul-form-actions">
                    <button className="haul-btn" onClick={() => setConfirm('')}>{t.cancel}</button>
                    <button className="haul-btn haul-btn-primary" onClick={() => { setConfirm(''); disconnectList(); }}>{label}</button>
                </div>
            </div>
        </AccessibleDialog>}
    </>;
}
