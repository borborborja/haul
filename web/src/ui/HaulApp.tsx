import { useState } from 'react';
import { useShopStore } from '../store/shopStore';
import { useIsDesktop, palette, cssVars, FONT_SANS } from './theme';
import PhoneApp from './mobile/PhoneApp';
import DesktopApp from './desktop/DesktopApp';
import { ProductFlowProvider } from './shared/ProductFlow';
import { SyncPanelContext } from './shared/useSyncStatus';
import SyncDialog from './shared/SyncDialog';
import './shared/productFlow.css';
import './shared/shopping.css';

type Props = { invitation?: string | null; onDismissInvitation?: () => void; openSettings?: () => void };

export default function HaulApp({ invitation, onDismissInvitation }: Props) {
    const isDark = useShopStore(s => s.isDark);
    const isDesktop = useIsDesktop();
    const [showSync, setShowSync] = useState<'share' | 'join' | null>(null);
    const p = palette(isDark);
    return (
        <div className="haul-flow" style={{ ...cssVars(p), fontFamily: FONT_SANS, background: p.bg, minHeight: '100dvh' }}>
            <SyncPanelContext.Provider value={mode => setShowSync(mode || 'share')}>
                <ProductFlowProvider>{isDesktop ? <DesktopApp /> : <PhoneApp />}</ProductFlowProvider>
                {(showSync || invitation) && <SyncDialog initialCode={invitation || ''} joinInitially={showSync === 'join'} onClose={() => {
                    setShowSync(null);
                    if (invitation) onDismissInvitation?.();
                }} />}
            </SyncPanelContext.Provider>
        </div>
    );
}
