import { useState } from 'react';
import { Check, Copy, Link2, MessageCircle, Send } from 'lucide-react';
import { actions } from '../../data/actions';
import { tt } from '../../data/i18n';
import { pb } from '../../lib/pocketbase';
import { useShopStore } from '../../store/shopStore';
import { shareUrl, type ShareMode } from '../share/shareApi';
import AccessibleDialog from './AccessibleDialog';

interface ShareState { token: string; mode: ShareMode | '' }

export default function PublicShareButton({ recordId }: { recordId: string | null }) {
    const lang = useShopStore(s => s.lang);
    const t = tt(lang);
    const a = actions(lang);
    const [open, setOpen] = useState(false);
    const [state, setState] = useState<ShareState | null>(null);
    const [busy, setBusy] = useState(false);
    const [message, setMessage] = useState('');
    const [error, setError] = useState('');
    const modes = [
        { key: 'read', label: t.shareModeRead, sub: t.shareModeReadSub },
        { key: 'shop', label: t.shareModeShop, sub: t.shareModeShopSub },
        { key: 'plan', label: t.shareModePlan, sub: t.shareModePlanSub },
    ] as const;

    const run = async (action: (path: string) => Promise<ShareState>) => {
        if (!recordId || busy) return;
        setBusy(true); setMessage(''); setError('');
        try { setState(await action(`/api/shoplist/lists/${recordId}/share`)); }
        catch (e) {
            const status = (e as { status?: number }).status;
            setError(status === 403 ? a.ownerOnly : status === 401 || status === 404 ? a.noPermission : a.actionFailed);
        } finally { setBusy(false); }
    };
    const load = () => run(path => pb.send<ShareState>(path, { method: 'GET' }));
    const choose = (mode: ShareMode, rotate = false) => run(async path => {
        const res = await pb.send<ShareState>(path, { method: 'POST', body: { mode, rotate } });
        if (!res.token || res.mode !== mode) throw new Error('Missing public link');
        return res;
    });
    const revoke = () => run(async path => {
        await pb.send(path + '/revoke', { method: 'POST' });
        return { token: '', mode: '' };
    });
    const link = state?.token && state.mode ? shareUrl(state.token, pb.baseURL) : '';
    const copy = async () => {
        try { await navigator.clipboard.writeText(link); setMessage(t.linkCopied); }
        catch { setMessage(a.manualCopy); }
    };

    return <>
        <button type="button" className="haul-btn" disabled={!recordId} onClick={() => {
            setOpen(true); setState(null); void load();
        }}><Link2 size={17} />{t.publicLink}</button>
        {open && recordId && <AccessibleDialog title={t.publicLink} onClose={() => setOpen(false)}>
            <div className="haul-form" aria-busy={busy}>
                <p className="haul-help">{t.publicLinkSub}</p>
                <strong>{t.chooseAccess}</strong>
                {modes.map(m => <button key={m.key} type="button" className="haul-btn haul-permission"
                    aria-pressed={m.key === state?.mode} disabled={busy || !state} onClick={() => void choose(m.key)}>
                    <strong>{m.label} {m.key === state?.mode && <Check size={16} />}</strong>
                    <span className="haul-help">{m.sub}</span>
                </button>)}
                {busy && <progress className="haul-share-progress" />}
                {error && <p className="haul-error" role="alert">{error}</p>}
                {!state && !busy && <button className="haul-btn" onClick={() => void load()}>{t.retry}</button>}
                {link && state?.mode && <>
                    <label className="haul-field">{t.sharingActive}
                        <input className="haul-input" value={link} readOnly onFocus={e => e.currentTarget.select()} />
                    </label>
                    <div className="haul-handoff">
                        <button className="haul-btn haul-btn-primary" disabled={busy} onClick={() => void copy()}><Copy size={16} />{t.copyLink}</button>
                        <button className="haul-btn" aria-label="WhatsApp" disabled={busy}
                            onClick={() => window.open('https://wa.me/?text=' + encodeURIComponent(link), '_blank', 'noopener')}><MessageCircle size={18} /></button>
                        <button className="haul-btn" aria-label="Telegram" disabled={busy}
                            onClick={() => window.open('https://t.me/share/url?url=' + encodeURIComponent(link), '_blank', 'noopener')}><Send size={18} /></button>
                    </div>
                    {message && <p className="haul-help" role="status">{message}</p>}
                    <button className="haul-btn" disabled={busy} onClick={() => { if (state.mode) void choose(state.mode, true); }}>{t.regenerate}</button>
                    <button className="haul-btn haul-btn-quiet" disabled={busy} onClick={() => void revoke()}>{t.stopSharing}</button>
                </>}
            </div>
        </AccessibleDialog>}
    </>;
}
