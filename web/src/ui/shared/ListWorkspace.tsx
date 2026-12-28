import { AlignJustify, ChevronDown, Clock, LayoutGrid, List, ListChecks, ShoppingCart, Trash2 } from 'lucide-react';
import { actions } from '../../data/actions';
import { useShopStore } from '../../store/shopStore';
import { useHaulModel } from './model';
import { useAutoClean } from './useAutoClean';
import ProgressRing from './ProgressRing';
import ProductRows from './ProductRows';
import { ListStorageHint } from './SyncButton';

export function ListTitle({ onClick }: { onClick: () => void }) {
    const { t, lang, listSummaries } = useHaulModel();
    const name = useShopStore(s => s.listName) || t.myList;
    const active = listSummaries.find(list => list.active);
    return <h1 className="haul-title"><button onClick={onClick} aria-label={name + ' · ' + actions(lang).myLists} aria-haspopup="dialog">
        <span aria-hidden="true">{active?.emoji}</span><span>{name}</span><ChevronDown size={18} />
    </button></h1>;
}

export function ModeSwitch() {
    const { t } = useHaulModel();
    const mode = useShopStore(s => s.appMode);
    const set = useShopStore(s => s.setAppMode);
    return <div className="haul-modes">
        <button aria-pressed={mode === 'planning'} onClick={() => set('planning')}><ListChecks size={18} />{t.plan}</button>
        <button aria-pressed={mode === 'shopping'} onClick={() => set('shopping')}><ShoppingCart size={17} />{t.shop}</button>
    </div>;
}

function ShopProgress() {
    const { t, done, frac, total } = useHaulModel();
    const auto = useAutoClean();
    const enabled = useShopStore(s => s.autoClearEnabled);
    const toggle = useShopStore(s => s.setAutoClearEnabled);
    if (!total) return null;
    return <section className="haul-progress">
        <ProgressRing size={76} stroke={8} frac={frac} track="var(--line)"><strong>{Math.round(frac * 100)}%</strong></ProgressRing>
        <div><h2>{done === total ? t.allDoneTitle : t.leftN.replace('{n}', String(total - done))}</h2>
            <p className="haul-help">{t.completed} · {done} / {total}</p></div>
        <button className="haul-btn" aria-pressed={enabled} onClick={() => toggle(!enabled)} title={t.autocleanItems}>
            <Clock size={17} />{t.autoclean}{auto.active && <span>{auto.label}</span>}
        </button>
    </section>;
}

export default function ListWorkspace() {
    const { lang, t, pending, done } = useHaulModel();
    const a = actions(lang);
    const mode = useShopStore(s => s.appMode);
    const view = useShopStore(s => s.viewMode);
    const setView = useShopStore(s => s.setViewMode);
    const clear = useShopStore(s => s.clearCompleted);
    const empty = useShopStore(s => !s.sync.recordId && !s.sync.code && !s.listName && s.items.length === 0);
    const shopping = mode === 'shopping';
    return <>
        {shopping && <ShopProgress />}
        {(pending.length > 0 || shopping && done > 0) && <div className="haul-list-tools">
            <h2>{a.remaining} <span>{pending.length}</span></h2>
            <div aria-label={t.view} role="group">{([['list', a.listView, List], ['compact', a.compactView, AlignJustify], ['grid', a.gridView, LayoutGrid]] as const).map(([key, label, Icon]) =>
                <button className="haul-icon" key={key} aria-label={label} title={label} aria-pressed={view === key} onClick={() => setView(key)}><Icon size={18} /></button>)}
            </div>
        </div>}
        {empty && <div className="haul-storage-hint"><ListStorageHint starter /></div>}
        <ProductRows shopping={shopping} />
        {shopping && done > 0 && <button className="haul-btn haul-clear-completed" onClick={clear}><Trash2 size={16} />{t.clear} {t.completed.toLowerCase()}</button>}
    </>;
}
