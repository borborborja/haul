import { useState } from 'react';
import { Copy, UserPlus, Users } from 'lucide-react';
import { useShopStore } from '../../store/shopStore';
import { actions } from '../../data/actions';
import { tt } from '../../data/i18n';
import { pb } from '../../lib/pocketbase';
import { listMembers, addAdmin, fetchAdminLink, removeMember, avatarSrc, type Member } from './membersApi';
import { shareUrl } from '../share/shareApi';
import AccessibleDialog from './AccessibleDialog';

const PALETTE = ['#10B981', '#0EA5E9', '#6366F1', '#EC4899', '#F59E0B', '#EF4444', '#14B8A6', '#8B5CF6'];

function Avatar({ m, name, size = 36 }: { m: Member; name: string; size?: number }) {
    const src = avatarSrc(m.avatarUrl);
    const bg = m.color || PALETTE[(name.charCodeAt(0) || 0) % PALETTE.length];
    if (src) return <img src={src} alt="" style={{ width: size, height: size, borderRadius: '50%', objectFit: 'cover', flexShrink: 0 }} />;
    return (
        <div style={{ width: size, height: size, borderRadius: '50%', background: bg, color: '#fff', display: 'flex', alignItems: 'center', justifyContent: 'center', fontWeight: 700, fontSize: size * 0.42, flexShrink: 0 }}>
            {name.charAt(0).toUpperCase()}
        </div>
    );
}

// Short, locale-agnostic relative time for "last active".
function ago(iso: string, neverLabel: string, now: string) {
    if (!iso) return neverLabel;
    const t = Date.parse(iso.replace(' ', 'T'));
    if (Number.isNaN(t)) return neverLabel;
    const s = Math.max(0, (Date.now() - t) / 1000);
    if (s < 90) return now;
    const m = Math.floor(s / 60); if (m < 60) return `${m}m`;
    const h = Math.floor(m / 60); if (h < 24) return `${h}h`;
    return `${Math.floor(h / 24)}d`;
}

export default function MembersButton({ recordId }: { recordId: string | null }) {
    const lang = useShopStore(s => s.lang);
    const auth = useShopStore(s => s.auth);
    const a = actions(lang);
    const t = tt(lang);
    const [open, setOpen] = useState(false);
    const [members, setMembers] = useState<Member[] | null>(null);
    const [email, setEmail] = useState('');
    const [message, setMessage] = useState('');
    const [error, setError] = useState('');
    const [adminUrl, setAdminUrl] = useState('');
    const [busy, setBusy] = useState(false);

    const run = async (action: (id: string) => Promise<void>) => {
        if (!recordId || busy) return;
        setBusy(true); setMessage(''); setError('');
        try { await action(recordId); }
        catch (e) {
            const status = (e as { status?: number }).status;
            setError(status === 401 || status === 403 || status === 404 ? a.noPermission : a.actionFailed);
        } finally { setBusy(false); }
    };

    const load = () => run(async id => { setMembers(await listMembers(id)); });
    const invite = () => run(async id => {
        const res = await addAdmin(id, email.trim());
        if (res.noAccount) { setMessage(t.emailNoAccount); return; }
        if (res.invited) setMessage(a.invited);
        else if (res.alreadyMember) setMessage(a.alreadyMember);
        else if (res.ok) {
            setMessage(t.adminAdded);
            setMembers(await listMembers(id));
        } else { setError(a.actionFailed); return; }
        setEmail('');
    });
    const copyAdminLink = () => run(async id => {
        const client = pb;
        const { token } = await fetchAdminLink(id);
        const current = useShopStore.getState();
        if (client !== pb || current.sync.recordId !== id || current.auth.userId !== auth.userId) return;
        if (!token) { setError(a.actionFailed); return; }
        const url = shareUrl(token, client.baseURL);
        setAdminUrl(url);
        try { await navigator.clipboard.writeText(url); setMessage(t.linkCopied); }
        catch { setMessage(a.manualCopy); }
    });
    const kick = (userId: string) => run(async id => {
        await removeMember(id, userId);
        setMembers(previous => previous?.filter(m => m.userId !== userId) ?? null);
    });
    const roleLabel = (role: Member['role']) => role === 'owner' ? t.roleOwner : role === 'admin' ? t.roleAdmin : t.roleGuest;
    const displayName = (m: Member) => {
        if (m.name && m.name !== 'Guest') return m.name;
        if (m.userId !== auth.userId) return t.roleGuest;
        return auth.isLoggedIn && auth.email ? auth.email : a.you;
    };

    return <>
        <button type="button" className="haul-btn" disabled={!recordId} onClick={() => {
            setOpen(true); setAdminUrl(''); setEmail(''); setMembers(null); void load();
        }}><Users size={17} />{t.members}</button>
        {open && recordId && <AccessibleDialog title={t.members} onClose={() => setOpen(false)}>
            <div className="haul-form" aria-busy={busy}>
                {members?.map(m => <div key={m.userId} className="haul-member">
                    <Avatar m={m} name={displayName(m)} />
                    <div className="haul-member-info">
                        <strong>{displayName(m)}</strong>
                        <p className="haul-help">{roleLabel(m.role)} · {ago(m.lastActiveAt, t.neverActive, a.present)}</p>
                    </div>
                    {m.role !== 'owner' && m.userId !== auth.userId &&
                        <button type="button" className="haul-btn haul-btn-quiet" disabled={busy} onClick={() => void kick(m.userId)}>{t.remove}</button>}
                </div>)}
                {members && <>
                    <form className="haul-form" onSubmit={event => { event.preventDefault(); void invite(); }}>
                        <label className="haul-field"><span><UserPlus size={16} /> {t.addAdmin}</span>
                            <input className="haul-input" value={email} required type="email" placeholder={t.email} autoComplete="email" disabled={busy}
                                onChange={event => { setEmail(event.target.value); setError(''); setMessage(''); }} />
                        </label>
                        <button type="submit" className="haul-btn haul-btn-primary" disabled={busy || !email.trim()}>{t.adminByEmail}</button>
                    </form>
                    <p className="haul-help">{a.adminHint}</p>
                    <button className="haul-btn" type="button" disabled={busy} onClick={() => void copyAdminLink()}><Copy size={17} />{t.copyAdminLink}</button>
                    {adminUrl && <input className="haul-input" aria-label={t.copyAdminLink} readOnly value={adminUrl} onFocus={e => e.currentTarget.select()} />}
                </>}
                {busy && <progress className="haul-share-progress" />}
                {error && <p className="haul-error" role="alert">{error}</p>}
                {!members && !busy && <button className="haul-btn" onClick={() => void load()}>{t.retry}</button>}
                {message && <p className="haul-help" role="status">{message}</p>}
            </div>
        </AccessibleDialog>}
    </>;
}
