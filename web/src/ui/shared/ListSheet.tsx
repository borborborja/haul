import { useContext, useState } from 'react';
import { Check, Pencil, Plus, Users } from 'lucide-react';
import { actions } from '../../data/actions';
import { useShopStore } from '../../store/shopStore';
import { useHaulModel } from './model';
import AccessibleDialog from './AccessibleDialog';
import { SyncPanelContext } from './useSyncStatus';

const icons = ['🛒', '🏡', '🥕', '🍞', '🥗', '🧼', '🐾', '🎉', '🏖️', '💊'];

export default function ListSheet({ onClose, createInitially }: { onClose: () => void; createInitially?: boolean }) {
    const { t, lang, listSummaries } = useHaulModel();
    const a = actions(lang);
    const active = listSummaries.find(l => l.active);
    const [mode, setMode] = useState<'create' | 'rename' | null>(createInitially ? 'create' : null);
    const [name, setName] = useState('');
    const [emoji, setEmoji] = useState('🛒');
    const sync = useContext(SyncPanelContext);
    const title = mode === 'create' ? t.createList : mode ? a.rename : a.myLists;
    return <AccessibleDialog title={title} onClose={onClose}>
        {mode ? <form className="haul-form" onSubmit={event => {
            event.preventDefault();
            const value = name.trim();
            if (!value) return;
            const store = useShopStore.getState();
            if (mode === 'create') store.createList(value, emoji);
            else { store.setListName(value); if (emoji !== active?.emoji) store.setActiveListEmoji(emoji); }
            onClose();
        }}>
            <label className="haul-field">{t.enterListName.replace(/:$/, '')}
                <input data-autofocus className="haul-input" value={name} onChange={e => setName(e.target.value)} required maxLength={120} />
            </label>
            <div className="haul-product-chips">{icons.map(icon => <button key={icon} type="button" className="haul-chip" aria-pressed={emoji === icon} onClick={() => setEmoji(icon)}>{icon}</button>)}</div>
            {mode === 'create' && <p className="haul-help">{a.newListHint}</p>}
            <div className="haul-form-actions">
                <button type="button" className="haul-btn" onClick={onClose}>{t.cancel}</button>
                <button type="submit" className="haul-btn haul-btn-primary" disabled={!name.trim()}>{mode === 'create' ? t.createList : t.save}</button>
            </div>
        </form> : <div className="haul-form haul-list-picker">
            {listSummaries.map(l => <button key={l.id} className="haul-btn" aria-current={l.active ? 'page' : undefined} onClick={() => {
                useShopStore.getState().switchList(l.id);
                onClose();
            }}>
                <span aria-hidden="true">{l.emoji}</span><strong>{l.name || t.myList}</strong><small>{l.progress}</small>
                {l.active && <Check size={18} />}
            </button>)}
            <button className="haul-btn haul-btn-quiet" onClick={() => { setName(active?.name || ''); setEmoji(active?.emoji || icons[0]); setMode('rename'); }}><Pencil size={17} />{a.rename}</button>
            <button className="haul-btn" onClick={() => { onClose(); sync('join'); }}><Users size={17} />{a.joinList}</button>
            <button className="haul-btn haul-btn-primary" onClick={() => setMode('create')}><Plus size={17} />{t.createList}</button>
        </div>}
    </AccessibleDialog>;
}
