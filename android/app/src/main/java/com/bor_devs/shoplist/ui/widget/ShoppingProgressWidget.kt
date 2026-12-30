package com.bor_devs.shoplist.ui.widget

import androidx.glance.appwidget.GlanceAppWidget

class ShoppingProgressWidget : HaulWidget() {
    override val progressOnly = true
}

class ShoppingProgressWidgetReceiver : HaulWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ShoppingProgressWidget()
}
