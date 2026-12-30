package com.bor_devs.shoplist.ui.widget

import android.content.Context

/** A pinned list never silently becomes a different list when it is removed. */
object WidgetPrefs {
    const val ACTIVE = "__active__"
    private const val FILE = "haul_widgets"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun setListId(context: Context, id: Int, listId: String) {
        prefs(context).edit().putString("list_$id", listId)
            .remove("scope_$id").remove("view_$id").remove("page_$id").apply()
    }

    fun getListId(context: Context, id: Int): String =
        prefs(context).getString("list_$id", ACTIVE) ?: ACTIVE

    internal fun view(context: Context, id: Int, listId: String): WidgetView {
        val store = prefs(context)
        if (store.getString("scope_$id", null) != listId) return WidgetView()
        val mode = WidgetMode.entries.find { it.name == store.getString("view_$id", null) }
        return WidgetView(mode ?: WidgetMode.ITEMS, store.getInt("page_$id", 0))
    }

    internal fun show(context: Context, id: Int, listId: String, view: WidgetView) {
        prefs(context).edit().putString("scope_$id", listId)
            .putString("view_$id", view.mode.name).putInt("page_$id", view.page).apply()
    }

    fun remove(context: Context, id: Int) {
        prefs(context).edit().remove("list_$id").remove("scope_$id")
            .remove("view_$id").remove("page_$id").apply()
    }
}
