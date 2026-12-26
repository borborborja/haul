import { useState } from 'react';
import { Settings } from 'lucide-react';
import { useShopStore } from '../../store/shopStore';
import { tt } from '../../data/i18n';
import { useProductFlow } from '../shared/productFlowContext';
import CatalogPanel from '../shared/CatalogPanel';
import ListWorkspace, { ListTitle, ModeSwitch } from '../shared/ListWorkspace';
import QuickAdd from '../shared/QuickAdd';
import SyncButton from '../shared/SyncButton';
import ListSheet from '../shared/ListSheet';
import SettingsScreen from './SettingsScreen';

export default function PhoneApp() {
    const flow = useProductFlow();
    const t = tt(useShopStore(s => s.lang));
    const active = useShopStore(s => s.activeListId);
    const [lists, setLists] = useState(false);
    if (flow.screen === 'settings') return <SettingsScreen onClose={() => flow.setScreen('app')} />;
    return <div className="haul-phone">
        <header>
            <div className="haul-titlebar">
                <ListTitle onClick={() => setLists(true)} />
                <SyncButton compact />
                <button className="haul-icon" aria-label={t.settings} onClick={() => flow.setScreen('settings')}><Settings size={21} /></button>
            </div>
            <ModeSwitch />
        </header>
        <div className="haul-add-area"><QuickAdd key={active} /></div>
        {flow.catalogOpen && <CatalogPanel onClose={() => flow.setCatalogOpen(false)} />}
        <main><ListWorkspace /></main>
        {lists && <ListSheet onClose={() => setLists(false)} />}
    </div>;
}
