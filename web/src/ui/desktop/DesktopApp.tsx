import { useState } from 'react';
import { Moon, Plus, Settings, Sun } from 'lucide-react';
import { useShopStore } from '../../store/shopStore';
import { actions } from '../../data/actions';
import { useHaulModel } from '../shared/model';
import { useProductFlow } from '../shared/productFlowContext';
import CatalogPanel from '../shared/CatalogPanel';
import ListSheet from '../shared/ListSheet';
import ListWorkspace, { ListTitle, ModeSwitch } from '../shared/ListWorkspace';
import QuickAdd from '../shared/QuickAdd';
import SyncButton from '../shared/SyncButton';
import Avatar from '../shared/Avatar';
import DesktopSettings from './DesktopSettings';

export default function DesktopApp() {
    const { t, lang, listSummaries } = useHaulModel();
    const flow = useProductFlow();
    const auth = useShopStore(s => s.auth);
    const dark = useShopStore(s => s.isDark);
    const active = useShopStore(s => s.activeListId);
    const setTheme = useShopStore(s => s.setTheme);
    const switchList = useShopStore(s => s.switchList);
    const [lists, setLists] = useState<'create' | 'browse' | null>(null);
    const a = actions(lang);
    return <div className="haul-desktop">
        <aside className="haul-sidebar" aria-label={a.myLists}>
            <div className="haul-brand"><img src="/favicon.svg" alt="" width={38} height={38} />Haul</div>
            <h2>{a.myLists}</h2>
            <nav>{listSummaries.map(list => <button key={list.id} onClick={() => {
                if (!list.active) switchList(list.id);
                else if (flow.screen === 'settings') flow.setScreen('app');
                else setLists('browse');
            }} aria-current={list.active ? 'page' : undefined}>
                <span aria-hidden="true">{list.emoji}</span><span>{list.name || t.myList}</span><small>{list.progress}</small>
            </button>)}</nav>
            <button className="haul-btn haul-btn-quiet" onClick={() => setLists('create')}><Plus size={17} />{t.createList}</button>
            <div className="haul-profile">
                <div className="haul-themes">
                    <button aria-pressed={!dark} onClick={() => setTheme('light')}><Sun size={16} />{t.light}</button>
                    <button aria-pressed={dark} onClick={() => setTheme('dark')}><Moon size={16} />{t.dark}</button>
                </div>
                <button className="haul-account" aria-label={t.settings} onClick={() => flow.setScreen('settings')}>
                    <Avatar name={auth.username || auth.email} url={auth.avatarUrl} color={auth.avatarColor} size={33} />
                    <span>{auth.username || auth.email || 'Haul'}</span><Settings size={19} />
                </button>
            </div>
        </aside>
        <div className="haul-desktop-body">
            {flow.screen === 'settings' ? <DesktopSettings onClose={() => flow.setScreen('app')} /> : <>
                <header className="haul-titlebar">
                    <ListTitle onClick={() => setLists('browse')} />
                    <SyncButton /><ModeSwitch />
                </header>
                <div className="haul-split">
                    <div className="haul-workspace">
                        <div className="haul-add-area"><QuickAdd key={active} /></div>
                        <main><ListWorkspace /></main>
                    </div>
                    {flow.catalogOpen && <aside className="haul-catalog-side"><CatalogPanel onClose={() => flow.setCatalogOpen(false)} /></aside>}
                </div>
            </>}
        </div>
        {lists && <ListSheet createInitially={lists === 'create'} onClose={() => setLists(null)} />}
    </div>;
}
