import { memo, type CSSProperties } from 'react';
import { Check, ChevronDown, Pencil, Plus, Trash2 } from 'lucide-react';
import { useShopStore } from '../../store/shopStore';
import { tt } from '../../data/i18n';
import type { ShopItem } from '../../types';
import { useHaulModel } from './model';
import { useProductFlow } from './productFlowContext';
import { attribution } from './attribution';
import { catColor } from '../theme';
import { StarterProducts } from './QuickAdd';

export const ProductRow = memo(function ProductRow({ item, shopping = false }: { item: ShopItem; shopping?: boolean }) {
    const flow = useProductFlow();
    const t = tt(useShopStore(s => s.lang));
    const color = useShopStore(s => s.categories[item.category]?.color);
    const toggle = useShopStore(s => s.toggleCheck);
    const person = item.checked ? item.checkedBy : item.addedBy;
    const credit = person && person !== 'Guest' ? attribution(item, t) : '';
    const content = <div className="haul-item-main">
        <div className="haul-item-name">{item.name}</div>
        {item.quantity && <span className="haul-quantity">{item.quantity}</span>}
        {item.note && <div className="haul-item-detail">{item.note}</div>}
        {credit && <div className="haul-item-detail haul-credit">{credit}</div>}
    </div>;
    return <div className="haul-item" style={{ '--category': catColor(item.category, color) } as CSSProperties}>
        {shopping ? <button type="button" className="haul-purchase" role="checkbox" aria-checked={item.checked} aria-label={`${t.purchased}: ${item.name}`} onClick={() => toggle(item.id)}>
            <span className="haul-checkmark">{item.checked && <Check size={17} strokeWidth={3} />}</span>{content}
        </button> : content}
        <div className="haul-item-actions">
            <button type="button" className="haul-icon" aria-label={`${t.edit}: ${item.name}`} onClick={() => flow.openEdit(item)}><Pencil size={16} /></button>
            <button type="button" className="haul-icon haul-remove" aria-label={`${t.remove}: ${item.name}`} onClick={() => void flow.removeItem(item)}><Trash2 size={16} /></button>
        </div>
    </div>;
});

export default function ProductRows({ shopping = false }: { shopping?: boolean }) {
    const { groups, t, recent, completed, total } = useHaulModel();
    const flow = useProductFlow();
    const view = useShopStore(s => s.viewMode);
    const separate = useShopStore(s => !s.showCompletedInline);
    const rows = (items: ShopItem[]) => <div className={view === 'grid' ? 'haul-item-grid' : 'haul-item-list'}>
        {items.map(item => <ProductRow key={item.externalId || item.id} item={item} shopping={shopping} />)}
    </div>;
    return <div className={`haul-products view-${view}`}>
        <div className={shopping ? 'haul-shopping-board' : 'haul-planning-board'}>
            {groups.map(group => <section className="haul-group" key={group.key} aria-label={group.label} style={{ '--haul-category-color': group.color } as CSSProperties}>
                <div className="haul-group-heading"><span aria-hidden="true">{group.emoji}</span>
                    <h2>{group.label} <small>{group.count}</small></h2>
                    <button className="haul-icon" aria-label={t.createProduct + ' · ' + group.label} onClick={() => flow.openCreate(group.key)}><Plus size={19} /></button>
                </div>
                {rows(group.items)}
            </section>)}
        </div>
        {!groups.length && (!shopping || !total) && !recent.length && <StarterProducts />}
        {shopping && separate && completed.length > 0 && <details className="haul-history" open>
            <summary><ChevronDown size={16} />{t.completed}<small>{completed.length}</small></summary>{rows(completed)}
        </details>}
        {!shopping && recent.length > 0 && <details className="haul-history" open={!groups.length}>
            <summary><ChevronDown size={16} />{t.previouslyUsed}<small>{recent.length}</small></summary>
            <div className="haul-product-chips">{recent.map(item => <button className="haul-chip" key={item.id} onClick={() => void flow.addQuick([{ name: item.name, category: item.category }])}>
                <Plus size={15} />{item.name}{item.quantity && <span className="haul-quantity">{item.quantity}</span>}</button>)}</div>
        </details>}
    </div>;
}
