package com.bor_devs.shoplist.domain

private const val amount = """(\d+(?:[.,]\d+|/\d+)?)"""
private const val unit = """(kg|g|gr|mg|ml|cl|dl|l|lb|oz|uds?|u|pcs?|packs?|litres?|litros?|liters?|grams?|gramos?|quilos?|kilos?|paquets?|paquetes?|bottles?|ampolles?|botellas?)"""
private val prefix = Regex("""^$amount\s*(?:$unit|[x×])?\s+(.+)$""", RegexOption.IGNORE_CASE)
private val suffix = Regex("""^(.+?)\s+$amount\s*$unit$""", RegexOption.IGNORE_CASE)
private val times = Regex("""^(.+?)\s+[x×]\s*(\d+)$""", RegexOption.IGNORE_CASE)
private val exception = Regex("""^\d+\s+(?:up\b|in\s+\d|en\s+\d)""", RegexOption.IGNORE_CASE)
private val bullet = Regex("""^(?:[-*•☐☑✓✔]|\[[ xX]?\])\s+""")
private val spaces = Regex("""\s+""")
private val notes = Regex("""\s+#\s*""")
private val connector = Regex("""^(?:(?:de|of)\s+|d['’])""", RegexOption.IGNORE_CASE)

/** Same short syntax as the web. A number on its own can be a product name. */
internal fun parseProduct(input: String): QuickDraft {
    val parts = input.trim().replaceFirst(bullet, "").replace(spaces, " ").split(notes)
    val text = parts.first()
    val note = parts.drop(1).joinToString(" # ").trim()
    if (!exception.containsMatchIn(text)) prefix.matchEntire(text)?.let {
        val (count, unit, rest) = it.destructured
        val name = if (unit.isEmpty()) rest else rest.replaceFirst(connector, "")
        return QuickDraft(name.trim(), "", "$count $unit".trim(), note)
    }
    suffix.matchEntire(text)?.let {
        val (name, count, unit) = it.destructured
        return QuickDraft(name.trim(), "", "$count $unit", note)
    }
    times.matchEntire(text)?.let {
        val (name, count) = it.destructured
        return QuickDraft(name.trim(), "", count, note)
    }
    return QuickDraft(text.trim(), "", note = note)
}

private val essentials = linkedMapOf(
    "milk" to "🥛", "bread" to "🍞", "eggs" to "🥚", "bananas" to "🍌", "tomatoes" to "🍅",
    "rice" to "🍚", "apples" to "🍎", "water" to "💧", "coffee" to "☕", "pasta" to "🍝",
)

/** Index once per list/catalog change. Typing never touches Room or the network. */
internal class QuickCatalog(
    val categories: Map<String, Category>,
    disabled: Set<String>,
    lang: Lang,
    items: List<ShopItem>,
) {
    private val byName = mutableMapOf<String, QuickDraft>()
    private val active = items.filter { it.inList && !it.checked }.associateBy { normalizeProductName(it.name) }
    private val previous = items.associateBy { normalizeProductName(it.name) }
    private val defaults = if ("other" in categories) "other" else categories.keys.firstOrNull().orEmpty()

    init {
        for (category in categories.values) for (product in category.items) {
            val canonical = product.en.ifBlank { product.es.ifBlank { product.ca } }.trim().lowercase()
            if (catalogVisibilityKey(product) in disabled || canonical in disabled) continue
            val keys = listOf(product.ca, product.en, product.es).map(::normalizeProductName).filter(String::isNotEmpty)
            val item = QuickDraft(product.forLang(lang), category.key, activeId = keys.firstNotNullOfOrNull { active[it]?.id })
            for (key in keys) byName.putIfAbsent(key, item)
        }
    }

    val starters: List<Pair<String, QuickDraft>> = essentials.mapNotNull { (key, icon) ->
        byName[key]?.takeIf { it.activeId == null }?.let { icon to it }
    }.ifEmpty {
        byName.values.distinct().filter { it.activeId == null }.take(8).map { categories.getValue(it.category).icon to it }
    }

    fun resolve(input: String): QuickDraft {
        val parsed = parseProduct(input)
        val key = normalizeProductName(parsed.name)
        val found = byName[key]
        val old = previous[key]
        return parsed.copy(
            name = found?.name ?: old?.name ?: parsed.name,
            category = found?.category ?: old?.category?.takeIf { it in categories } ?: guessCategory(key),
            activeId = active[key]?.id ?: found?.activeId,
        )
    }

    private fun guessCategory(key: String): String {
        val words = key.split(" ")
        for (size in minOf(4, words.size) downTo 1) {
            for (index in 0..words.size - size) {
                val part = words.subList(index, index + size).joinToString(" ")
                if (part.length >= 2) byName[part]?.let { return it.category }
            }
        }
        return defaults
    }

    fun suggestions(input: String, limit: Int = 6): List<QuickDraft> {
        val draft = resolve(input)
        val query = normalizeProductName(parseProduct(input).name)
        if (query.isBlank()) return emptyList()
        val name = normalizeProductName(draft.name)
        val matches = byName.entries.asSequence().filter { query in it.key }.sortedBy {
            when {
                it.key.startsWith(query) -> 0
                " $query" in it.key -> 1
                else -> 2
            }
        }.map { it.value }.distinctBy { it.name }.filter { normalizeProductName(it.name) != name }
            .take(limit - 1).map { it.copy(quantity = draft.quantity, note = draft.note) }
        return listOf(draft) + matches
    }

    fun review(input: String): List<QuickDraft> {
        val seen = hashSetOf<String>()
        return input.lineSequence().filter { it.isNotBlank() }.take(101).map {
            val draft = resolve(it)
            draft.copy(duplicate = !seen.add(normalizeProductName(draft.name)))
        }.toList()
    }
}
