import { lazy, Suspense, useState } from 'react';
import { Check, Copy, Link2, QrCode, RefreshCw, Share2, Users } from 'lucide-react';
import { useShopStore } from '../../store/shopStore';
import { pb } from '../../lib/pocketbase';
import { tt } from '../../data/i18n';
import { actions } from '../../data/actions';
import AccessibleDialog from './AccessibleDialog';
import { useAccountSync } from './useAccountSync';
import { useSyncStatus } from './useSyncStatus';
import { productErrorMessage } from './productMessages';
import { SharingActions } from './SharingActions';
import { ListStorageHint } from './SyncButton';

const QR = lazy(() => import('qrcode.react').then(m => ({ default: m.QRCodeSVG })));

export default function SyncDialog({ initialCode, joinInitially, onClose }: { initialCode: string; joinInitially?: boolean; onClose: () => void }) {
    const lang = useShopStore(s => s.lang);
    const t = tt(lang);
    const a = actions(lang);
    const { sync, status, pending, label, online, available, local, localLabel, linked, ready, error } = useSyncStatus();
    const { error: actionError, busy, join, createShared, setError } = useAccountSync();
    const name = useShopStore(s => s.listName) || t.myList;
    const auth = useShopStore(s => s.auth);
    const activeId = useShopStore(s => s.activeListId);
    const server = pb.baseURL.replace(/\/+$/, '');
    const target = JSON.stringify([server, auth.userId, activeId, sync.recordId]);
    const [confirm, setConfirm] = useState('');
    const [joining, setJoining] = useState(!!joinInitially);
    const others = useShopStore(s => s.activeUsers);
    const [input, setInput] = useState(initialCode);
    const [copied, setCopied] = useState('');
    const [manual, setManual] = useState('');
    const [qr, setQr] = useState(false);
    const code = ready && sync.owner ? sync.code || '' : '';
    const link = code ? pb.baseURL.replace(/\/+$/, '') + '/?c=' + encodeURIComponent(code) : '';
    const copy = async (value: string) => {
        setManual('');
        try {
            await navigator.clipboard.writeText(value);
            setCopied(value);
        } catch { setManual(value); }
    };
    const share = async () => {
        try { await navigator.share({ title: 'Haul · ' + name, url: link }); }
        catch (e) { if ((e as Error).name !== 'AbortError') void copy(link); }
    };
    const last = sync.lastSync && new Date(sync.lastSync).toLocaleTimeString(lang, { hour: '2-digit', minute: '2-digit', second: '2-digit' });
    const invite = <form className="haul-form haul-join" onSubmit={async e => {
        e.preventDefault();
        if (!busy && await join(input)) onClose();
    }}>
        <label className="haul-field"><span><Users size={18} /> {t.syncCode}</span>
            <input data-autofocus={initialCode ? true : undefined} value={input} placeholder={a.codeHint}
                className="haul-input" onChange={e => { setInput(e.target.value); setError(''); }}
                spellCheck={false} autoCorrect="off" autoComplete="off" autoCapitalize="characters" />
        </label>
        <p className="haul-help">{a.joinHelp}</p>
        <button type="submit" className="haul-btn haul-btn-primary" disabled={busy || !input.trim() || !online}>{busy ? a.connecting : t.join}</button>
        {actionError && <p className="haul-error" role="alert">{actionError}</p>}
    </form>;
    if (local && confirm === target) return <AccessibleDialog title={a.confirmSync.replace('{name}', name)} onClose={() => setConfirm('')}>
        <div className="haul-form haul-activation">
            <p>{a.upload}</p>
            <strong>{server}</strong>
            <span>{auth.isLoggedIn ? auth.email : a.deviceSession}</span>
            <p>{a.privateList}</p>
            <div className="haul-form-actions">
                <button className="haul-btn" onClick={() => setConfirm('')}>{t.cancel}</button>
                <button className="haul-btn haul-btn-primary" disabled={busy || !online} onClick={() => {
                    setConfirm(''); void createShared();
                }}>{a.activate}</button>
            </div>
            {!online && <p className="haul-help">{a.offline}</p>}
        </div>
    </AccessibleDialog>;
    if ((joining || initialCode) && available) return <AccessibleDialog title={a.joinList} onClose={onClose}>{invite}</AccessibleDialog>;
    return <AccessibleDialog title={a.syncTitle} onClose={busy ? () => {} : onClose}>
        <div className="haul-sync-state" data-status={status}>
            <div><h3>{name}</h3>
                <span role="status">{local ? localLabel : label}</span>
                {linked && last && <p className="haul-help">{a.lastSync} · {last}</p>}
            </div>
            {!local && <button className="haul-btn" disabled={!online || status === 'connecting'} onClick={() => window.dispatchEvent(new Event('haul:sync'))}>
                <RefreshCw size={17} />{a.syncNow}</button>}
        </div>
        {linked && online && others.length > 0 && <p className="haul-help">{a.present} · {others.map(u => u.username || 'Guest').join(', ')}</p>}
        {!!pending && <p className="haul-help">{a.pending.replace('{n}', String(pending))} · {a.savedHere}</p>}
        {error && <p className="haul-error" role="alert">{productErrorMessage(error, t)}</p>}
        {!available ? <p>{a.serverNeeded}</p> : code ? <div className="haul-code-panel">
            <h3>{a.pair}</h3><div className="haul-code">
                <code>{code.slice(0, 5)} {code.slice(5)}</code>
                <button className="haul-icon" title={a.copyCode} aria-label={a.copyCode} onClick={() => void copy(code)}>{copied === code ? <Check /> : <Copy size={18} />}</button>
            </div>
            <p className="haul-help">{a.shareHelp}</p>
            <div className="haul-handoff">
                <button className="haul-btn" onClick={() => void copy(link)}><Link2 size={17} />{copied === link ? t.linkCopied : t.copyLink}</button>
                {typeof navigator.share === 'function' && <button className="haul-btn" onClick={() => void share()}><Share2 size={17} />{a.share}</button>}
                <button className="haul-btn" aria-expanded={qr} onClick={() => setQr(!qr)}><QrCode size={18} />QR</button>
            </div>
            {qr && <figure><Suspense fallback={<QrCode size={32} />}><QR value={link} marginSize={4} size={188} title={a.scan} /></Suspense><figcaption className="haul-help">{a.scan}</figcaption></figure>}
            {copied === code && <span className="haul-help" role="status">{a.copied}</span>}
            {manual && <label className="haul-field">{a.manualCopy}<input className="haul-input" readOnly value={manual} onFocus={e => e.currentTarget.select()} /></label>}
        </div> : local ? <div className="haul-form">
            {!busy && <ListStorageHint />}
            <button className="haul-btn haul-btn-primary" disabled={busy || !online} onClick={() => setConfirm(target)}>
                <Share2 size={17} />{busy ? a.creating : a.activate}
            </button>
            {!online && <p className="haul-help">{a.offline}</p>}
            {actionError && <p className="haul-error" role="alert">{actionError}</p>}
        </div> : null}
        {linked && <SharingActions />}
        {available && <button className="haul-btn haul-btn-quiet haul-join-another" disabled={busy}
            onClick={() => { setError(''); setJoining(true); }}>{a.joinList}</button>}
    </AccessibleDialog>;
}
