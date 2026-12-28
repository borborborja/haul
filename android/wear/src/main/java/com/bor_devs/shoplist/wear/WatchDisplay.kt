package com.bor_devs.shoplist.wear

import android.content.SharedPreferences
import java.text.Collator
import java.util.Locale

internal enum class BoughtView { PHONE, END, INLINE, HIDDEN }

/** Presentation overrides belong to this watch. They never alter a phone snapshot. */
internal data class WatchDisplay(
    val compact: Boolean = false,
    val notes: Boolean = true,
    val alphabetical: Boolean = false,
    val bought: BoughtView = BoughtView.PHONE,
) {
    fun rows(items: List<WItem>, directory: WearDirectory?): WatchRows {
        val collator by lazy {
            Collator.getInstance(directory?.language?.let(Locale::forLanguageTag) ?: Locale.getDefault())
        }
        val byName = Comparator<WItem> { left, right -> collator.compare(left.name, right.name) }
        val ordered = if (alphabetical) items.sortedWith(byName) else items
        val inline = bought == BoughtView.INLINE || bought == BoughtView.PHONE && directory?.inlineBought == true
        val (done, pending) = ordered.partition { it.checked }
        return WatchRows(
            main = if (inline) ordered else pending,
            completed = when {
                inline -> emptyList()
                alphabetical -> done
                else -> done.sortedWith(byName)
            },
            boughtCount = done.size,
            hideCompleted = bought == BoughtView.HIDDEN,
        )
    }

    fun caption(row: WItem): String = listOf(row.quantity, if (notes) row.note else "")
        .filter(String::isNotBlank).joinToString(" · ")

    fun save(prefs: SharedPreferences) {
        prefs.edit().putBoolean("compact", compact).putBoolean("notes", notes)
            .putBoolean("alphabetical", alphabetical).putString("bought", bought.name).apply()
    }

    companion object {
        fun read(prefs: SharedPreferences) = WatchDisplay(
            compact = prefs.getBoolean("compact", false),
            notes = prefs.getBoolean("notes", true),
            alphabetical = prefs.getBoolean("alphabetical", false),
            bought = BoughtView.entries.firstOrNull { it.name == prefs.getString("bought", null) } ?: BoughtView.PHONE,
        )
    }
}

internal data class WatchRows(
    val main: List<WItem>,
    val completed: List<WItem>,
    val boughtCount: Int,
    val hideCompleted: Boolean,
)
