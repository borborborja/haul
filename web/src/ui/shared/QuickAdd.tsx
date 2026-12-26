import { useId, useMemo, useRef, useState } from 'react';
import { BookOpen, Check, ClipboardList, Pencil, Plus, Search, X } from 'lucide-react';
import { actions } from '../../data/actions';
import { tt } from '../../data/i18n';
import { useShopStore } from '../../store/shopStore';
import { useProductFlow } from './productFlowContext';
import { catLabel } from './model';
import { catalogMatches, normalizeProductSearch } from './productSearch';
import { parseProduct, quickCatalog, type QuickDraft } from './parseShopping';
import AccessibleDialog from './AccessibleDialog';

function useQuickCatalog() {
    const categories = useShopStore(s => s.categories);
    const hidden = useShopStore(s => s.disabledCategories);
    const disabled = useShopStore(s => s.disabledProducts);
    const lang = useShopStore(s => s.lang);
    const items = useShopStore(s => s.items);
    const catalog = useMemo(() => quickCatalog(categories, hidden, disabled, lang, items), [categories, hidden, disabled, lang, items]);
    return { categories, hidden, disabled, lang, items, ...catalog, t: tt(lang), a: actions(lang) };
}

export function StarterProducts() {
    const { starters, a } = useQuickCatalog();
    const flow = useProductFlow();
    if (!starters.length) return null;
    return <section className="haul-starters">
        <h2>{a.starter}</h2><p className="haul-help">{a.starterHint}</p>
        <div className="haul-product-chips">
            {starters.map(({ name, category, icon }) => <button key={category + name} className="haul-chip" onClick={() => void flow.addQuick([{ name, category }])}>
                <span aria-hidden="true">{icon}</span>{name}<Plus size={16} aria-hidden="true" />
            </button>)}
        </div>
    </section>;
}

function PasteList({ initial, close }: { initial: string; close: () => void }) {
    const { review, t, a, lang, categories, hidden } = useQuickCatalog();
    const flow = useProductFlow();
    const [text, setText] = useState(initial);
    const [overrides, setOverrides] = useState<Record<number, string>>({});
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const lines = useMemo(() => review(text), [text, review]);
    const drafts = lines.map((draft, i) => ({ ...draft, category: overrides[i] ?? draft.category }));
    const valid = drafts.filter(d => !d.active && !d.duplicate);
    const visible = Object.keys(categories).filter(k => !hidden.includes(k));
    const invalid = valid.some(d => !d.name || d.name.length > 200 || !d.category || (d.note?.length || 0) > 1000 || (d.quantity?.length || 0) > 80);
    const save = async () => {
        if (busy || !valid.length || invalid || drafts.length > 100) return;
        setBusy(true);
        try {
            if (await flow.addQuick(valid)) close();
            else setError(t.errorSaving);
        } finally { setBusy(false); }
    };
    return <AccessibleDialog title={a.paste} onClose={close}>
        <div className="haul-form">
            <label className="haul-field">{t.namePerLine}
                <textarea className="haul-input" rows={4} data-autofocus value={text} placeholder={a.pasteSample} maxLength={12000} disabled={busy}
                    onChange={e => { setText(e.target.value); setOverrides({}); setError(''); }} />
                <span className="haul-help">{a.pasteHint}</span>
            </label>
            {!!lines.length && lines.length <= 100 && <div>
                <h3>{a.review} · {valid.length} / {lines.length}</h3>
                <ul className="haul-review">{drafts.map((d, index) => <li key={index}>
                    <div><strong>{d.name}</strong><span>{[d.quantity, d.note].filter(Boolean).join(' · ')}</span></div>
                    {d.active || d.duplicate ? <span className="haul-help">{a.skipped}</span> :
                        <select aria-label={t.category + ' · ' + d.name} className="haul-input" value={d.category} disabled={busy}
                            onChange={e => setOverrides(v => ({ ...v, [index]: e.target.value }))}>
                            {visible.map(key => <option value={key} key={key}>{categories[key].icon} {catLabel(key, lang, categories[key].names)}</option>)}
                        </select>}
                </li>)}</ul>
            </div>}
            {(error || invalid || lines.length > 100) && <div className="haul-error" role="alert">{lines.length > 100 ? a.tooMany : error || t.invalidName}</div>}
            <div className="haul-form-actions haul-paste-actions">
                <button className="haul-btn" onClick={close}>{t.cancel}</button>
                <button className="haul-btn haul-btn-primary" disabled={busy || !valid.length || invalid || lines.length > 100} onClick={() => void save()}>{a.addCount.replace('{n}', String(valid.length))}</button>
            </div>
        </div>
    </AccessibleDialog>;
}

export default function QuickAdd() {
    const { resolve, categories, lang, hidden, disabled, items, t, a } = useQuickCatalog();
    const flow = useProductFlow();
    const [query, setQuery] = useState('');
    const [selected, setSelected] = useState(0);
    const [focused, setFocused] = useState(false);
    const [paste, setPaste] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const ref = useRef<HTMLInputElement>(null);
    const id = useId();
    const show = !!query.trim() && focused && paste === null;
    const draft = resolve(query);
    const q = parseProduct(query).name;
    const choices: QuickDraft[] = [draft];
    if (show) {
        const seen = new Set([normalizeProductSearch(draft.name)]);
        for (const match of catalogMatches(categories, q, lang, hidden, disabled, items)) {
            const name = normalizeProductSearch(match.name);
            if (seen.has(name)) continue;
            seen.add(name);
            choices.push({ ...resolve(match.name), name: match.name, category: match.key, quantity: draft.quantity, note: draft.note });
            if (choices.length === 6) break;
        }
    }
    const index = Math.min(selected, choices.length - 1);
    const clear = () => { setQuery(''); setSelected(0); ref.current?.focus(); };
    const add = async (choice: QuickDraft) => {
        if (busy || !choice.name) return;
        if (choice.active) { flow.openEdit(choice.active); return; }
        if (!choice.category) { flow.openCreate('', choice.name); return; }
        setBusy(true);
        ref.current?.focus();
        try {
            if (await flow.addQuick([choice])) {
                setQuery(value => value === query ? '' : value);
                setSelected(0);
            }
        } finally { setBusy(false); }
    };
    const details = () => {
        if (draft.active) { flow.openEdit(draft.active); return; }
        flow.setEditor({ mode: 'create', category: draft.category, name: draft.name, note: draft.note || '', quantity: draft.quantity || '',
            addToList: true, updateCatalog: false, bulk: false, bulkNames: '' });
        setQuery('');
    };
    return <div className="haul-quick">
        <div className="haul-quick-entry" onFocus={() => setFocused(true)} onBlur={e => {
            if (!e.currentTarget.contains(e.relatedTarget)) setFocused(false);
        }}>
            <div className="haul-quick-field">
                <Search size={19} aria-hidden="true" />
                <input ref={ref} role="combobox" aria-label={a.quick} placeholder={a.placeholder} value={query} autoComplete="off"
                    enterKeyHint="done" aria-expanded={show} aria-controls={show ? id : undefined} aria-autocomplete="list"
                    aria-activedescendant={show ? id + '-' + index : undefined}
                    onChange={e => { setSelected(0); setFocused(true); setQuery(e.target.value); }}
                    onPaste={e => {
                        const text = e.clipboardData.getData('text/plain').trim();
                        if (/\r?\n/.test(text)) { e.preventDefault(); setPaste(text); }
                    }}
                    onKeyDown={e => {
                        if (e.nativeEvent.isComposing) return;
                        if (e.key === 'Escape') { e.preventDefault(); clear(); }
                        if (!show) return;
                        if (e.key === 'Enter') { e.preventDefault(); void add(choices[index]); }
                        if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
                            e.preventDefault();
                            const next = (index + (e.key === 'ArrowDown' ? 1 : -1) + choices.length) % choices.length;
                            setSelected(next);
                            document.getElementById(id + '-' + next)?.scrollIntoView?.({ block: 'nearest' });
                        }
                    }} />
                {query && <button className="haul-icon" aria-label={t.clear} onClick={clear}><X size={18} /></button>}
                {query.trim() ? <button className="haul-icon haul-primary-icon" disabled={busy} aria-label={choices[index].active ? t.editProduct : t.add}
                    onMouseDown={e => e.preventDefault()} onClick={() => void add(choices[index])}>{choices[index].active ? <Pencil size={18} /> : <Plus size={23} />}</button>
                    : <button className="haul-icon" aria-label={a.paste} title={a.paste} onClick={() => setPaste('')}><ClipboardList size={20} /></button>}
            </div>
            {show && <div className="haul-suggestions" onMouseDown={e => e.preventDefault()}>
                <div role="listbox" aria-label={t.searchResults} id={id}>{choices.map((choice, i) => <button type="button" className="haul-suggestion" key={choice.category + choice.name} id={id + '-' + i}
                    role="option" aria-selected={index === i} onClick={() => void add(choice)}>
                    <span aria-hidden="true" className="haul-quick-emoji">{categories[choice.category]?.icon || '🛒'}</span>
                    <span><strong>{choice.name}</strong><small>{[catLabel(choice.category, lang, categories[choice.category]?.names), choice.note].filter(Boolean).join(' · ')}</small></span>
                    {choice.active ? <span className="haul-in-list"><Check size={14} />{t.alreadyInList}</span> : <>
                        {choice.quantity && <span className="haul-quantity">{choice.quantity}</span>}<Plus size={18} /></>}
                </button>)}</div>
                <button className="haul-adjust" onClick={details}><Pencil size={15} />{t.quantity} · {t.category} · {t.notes}</button>
            </div>}
        </div>
        <button className="haul-btn haul-quick-catalog" aria-label={t.addProducts} title={t.catalog} aria-expanded={flow.catalogOpen}
            onClick={() => flow.setCatalogOpen(!flow.catalogOpen)}>{flow.catalogOpen ? <X size={21} /> : <BookOpen size={21} />}<span>{t.catalog}</span></button>
        {paste !== null && <PasteList initial={paste} close={() => setPaste(null)} />}
    </div>;
}
