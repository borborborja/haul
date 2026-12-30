package com.bor_devs.shoplist.ui.widget

import androidx.glance.appwidget.GlanceAppWidget

/** Pending first, with a shortcut to undo purchases without opening Haul. */
class ShopModeWidget : HaulWidget() {
    override val shop = true
}

class ShopModeWidgetReceiver : HaulWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ShopModeWidget()
}
