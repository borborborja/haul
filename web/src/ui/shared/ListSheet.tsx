import { useContext, useEffect, useState } from 'react';
import { Check, Pencil, Plus, Trash2, Users } from 'lucide-react';
import { actions } from '../../data/actions';
import { listEmojis, listStrings } from '../../data/lists';
import { captureList, editSavedList, type ListTarget } from '../../lib/listDirectory';
import { useShopStore } from '../../store/shopStore';
import { useHaulModel } from './model';
import AccessibleDialog from './AccessibleDialog';
import ListRemoval from './ListRemoval';
import { SyncPanelContext } from './useSyncStatus';

interface Props {
    onClose: () => void;
    createInitially?: boolean;
    onJoinByCode?: () => void;
}
type Mode = { action: 'edit' | 'remove'; target: ListTarget } | { action: 'create' };

export default function ListSheet({ onClose, createInitially, onJoinByCode }: Props) {
    const { t, lang, listSummaries } = useHaulModel();
    const a = actions(lang);
    const label = listStrings(lang);
    const [mode, setMode] = useState<Mode | null>(createInitially ? { action: 'create' } : null);
    const [name, setName] = useState('');
    const [emoji, setEmoji] = useState(listEmojis[0]);
    const [busy, setBusy] = useState(false);
    const [failed, setFailed] = useState(false);
    const sync = useContext(SyncPanelContext);
    const title = mode?.action === 'create' ? t.createList : mode?.action === 'edit' ? label.edit :
        mode?.action === 'remove' ? label.title.replace('{name}', () => mode.target.list.name || t.myList) : a.myLists;

    // A second device may complete this removal while the dialog is open.
    const missing = mode && mode.action !== 'create' && !listSummaries.some(l => l.id === mode.target.list.id);
    useEffect(() => { if (missing && !busy) onClose(); }, [missing, busy, onClose]);

    const choose = (id: string, action: 'edit' | 'remove') => {
        const list = useShopStore.getState().lists.find(l => l.id === id);
        if (!list) return;
        setName(list.name || '');
        setEmoji(list.emoji || listEmojis[0]);
        setMode({ action, target: captureList(list) });
    };
    const custom = mode?.action === 'edit' && mode.target.list.emoji;
    const icons = custom && !listEmojis.includes(custom) ? [custom, ...listEmojis] : listEmojis;

    return <AccessibleDialog title={title} onClose={() => { if (!busy) onClose(); }}>
        {mode?.action === 'remove' ? <ListRemoval target={mode.target} onBusy={setBusy} busy={busy} onClose={onClose} /> :
            mode ? <form className="haul-form" onSubmit={event => {
                event.preventDefault();
                const value = name.trim();
                if (mode.action === 'create') {
                    if (!value) return;
                    useShopStore.getState().createList(value, emoji);
                } else {
                    try { editSavedList(mode.target, value || null, emoji); }
                    catch { setFailed(true); return; }
                }
                onClose();
            }}>
                <label className="haul-field">{t.enterListName.replace(/:$/, '')}
                    <div className="haul-list-name">
                        <span aria-hidden="true">{emoji}</span>
                        <input data-autofocus autoFocus className="haul-input" value={name} onChange={e => setName(e.target.value)}
                            required={mode.action === 'create'} placeholder={t.myList} maxLength={120} />
                    </div>
                </label>
                <fieldset className="haul-list-emojis">
                    <legend>{label.emoji}</legend>
                    <div>{icons.map(icon => <button key={icon} type="button" className="haul-icon" aria-pressed={emoji === icon} onClick={() => setEmoji(icon)}>{icon}</button>)}</div>
                </fieldset>
                {mode.action === 'create' ? <p className="haul-help">{a.newListHint}</p> :
                    !mode.target.list.isLocal && <p className="haul-help">{label.sharedEdit}</p>}
                {failed && <div role="alert" className="haul-error">{label.changed}</div>}
                <div className="haul-form-actions">
                    <button type="button" className="haul-btn" onClick={onClose}>{t.cancel}</button>
                    <button type="submit" className="haul-btn haul-btn-primary" disabled={failed || mode.action === 'create' && !name.trim()}>
                        {mode.action === 'create' ? t.createList : t.save}
                    </button>
                </div>
            </form> : <div className="haul-form haul-list-picker">
                {listSummaries.map(l => {
                    const name = l.name || t.myList;
                    return <div className="haul-list-entry" key={l.id}>
                        <button className="haul-btn" aria-current={l.active ? 'page' : undefined} onClick={() => {
                            useShopStore.getState().switchList(l.id);
                            onClose();
                        }}>
                            <span aria-hidden="true">{l.emoji}</span><strong>{name}<small>{l.progress} · {l.local ? a.localList : a.synced}</small></strong>
                            {l.active && <Check size={18} aria-hidden />}
                        </button>
                        <button className="haul-icon" aria-label={label.edit + ' · ' + name} title={label.edit} onClick={() => choose(l.id, 'edit')}><Pencil size={18} /></button>
                        <button className="haul-icon haul-remove" aria-label={label.remove + ' · ' + name} title={label.remove} onClick={() => choose(l.id, 'remove')}><Trash2 size={18} /></button>
                    </div>;
                })}
                <button className="haul-btn" onClick={() => { onClose(); if (onJoinByCode) onJoinByCode(); else sync('join'); }}><Users size={17} />{a.joinList}</button>
                <button className="haul-btn haul-btn-primary" onClick={() => setMode({ action: 'create' })}><Plus size={17} />{t.createList}</button>
            </div>}
    </AccessibleDialog>;
}
