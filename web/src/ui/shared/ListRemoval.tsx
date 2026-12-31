import { useEffect, useState } from 'react';
import { AlertTriangle, Trash2 } from 'lucide-react';
import { listStrings } from '../../data/lists';
import { tt } from '../../data/i18n';
import { ListAccessChanged, ServerUpgradeRequired } from '../../lib/listApi';
import { planRemoval, confirmRemoval, hasUnsyncedWork, type ListTarget, type RemovalPlan } from '../../lib/listDirectory';
import { useShopStore } from '../../store/shopStore';

export default function ListRemoval({ target, busy, onBusy, onClose }: {
    target: ListTarget; busy: boolean; onBusy: (value: boolean) => void; onClose: () => void;
}) {
    const lang = useShopStore(s => s.lang);
    const last = useShopStore(s => s.lists.every(l => l.id === target.list.id ||
        (!!target.list.recordId && !l.isLocal && l.recordId === target.list.recordId)));
    const pending = useShopStore(s => hasUnsyncedWork(s, target.list.id));
    const label = listStrings(lang);
    const [plan, setPlan] = useState<RemovalPlan>();
    const [everyone, setEveryone] = useState(false);
    const [attempt, setAttempt] = useState(0);
    const [error, setError] = useState<string>();
    const canDelete = plan?.access?.role === 'owner' || plan?.access?.role === 'admin';
    const global = canDelete && everyone;

    useEffect(() => {
        let cancelled = false;
        planRemoval(target).then(result => {
            if (!cancelled) setPlan(result);
        }).catch(e => {
            if (!cancelled) setError(e instanceof ServerUpgradeRequired ? label.upgrade :
                e instanceof ListAccessChanged ? label.changed : label.checkFailed);
        });
        return () => { cancelled = true; };
    }, [target, attempt, label]);

    const remove = async () => {
        if (busy || !plan) return;
        onBusy(true);
        try {
            await confirmRemoval(plan, global);
            onClose();
        } catch (e) {
            const status = (e as { status?: number })?.status;
            setError(e instanceof ListAccessChanged || status === 403 || status === 409 ? label.changed : label.failed);
        } finally {
            onBusy(false);
        }
    };
    return <div className="haul-form haul-list-removal">
        {error ? <div role="alert" className="haul-error">{error}</div> :
            !plan ? <p role="status">{label.checking}</p> :
                <>
                    {!global && <p>{plan.local ? label.local : !plan.access ? label.revoked : plan.account ? label.account : label.session}</p>}
                    {!global && plan.access?.role === 'owner' && <p className="haul-help">{label.transfer}</p>}
                    {!global && pending && <p className="haul-help">{label.pending}</p>}
                    {canDelete && <label className="haul-check">
                        <input type="checkbox" checked={everyone} disabled={busy} onChange={event => setEveryone(event.target.checked)} />
                        {label.all}
                    </label>}
                    {global && <div role="alert" className="haul-error"><AlertTriangle size={20} aria-hidden />{label.warning}</div>}
                    {last && <p className="haul-help">{label.last}</p>}
                </>}
        <div className="haul-form-actions">
            <button type="button" className="haul-btn" disabled={busy} onClick={onClose}>{tt(lang).cancel}</button>
            {error ? <button className="haul-btn haul-btn-primary" onClick={() => {
                setPlan(undefined); setEveryone(false); setError(undefined); setAttempt(n => n + 1);
            }}>{label.retry}</button> :
                plan && <button className="haul-btn haul-list-confirm" type="button" disabled={busy} aria-busy={busy} onClick={remove}>
                    <Trash2 size={17} aria-hidden />
                    {plan.local ? label.remove : global ? label.all : !plan.access ? label.copy : plan.account ? label.me : label.leave}
                </button>}
        </div>
    </div>;
}
