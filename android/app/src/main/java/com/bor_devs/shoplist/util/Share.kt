package com.bor_devs.shoplist.util

import android.content.Context
import android.content.Intent
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Opens the Android share sheet with a join link/code. */
fun shareText(context: Context, subject: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, subject).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    })
}

/** Builds the deep-link URL for a sync code (matches the web app links). */
fun joinLink(server: String, code: String): String = server.trimEnd('/') + "/?c=" + code

internal fun isValidServerUrl(url: String): Boolean = url.trim().toHttpUrlOrNull()?.let {
    it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
} == true

/** Only accept links from the user's configured instance. */
fun invitationCode(input: String, server: String): String? {
    val text = input.trim()
    val code = if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
        val link = text.toHttpUrlOrNull() ?: return null
        val base = server.toHttpUrlOrNull() ?: return null
        if (link.scheme != base.scheme || link.host != base.host || link.port != base.port ||
            link.encodedPath.trimEnd('/') != base.encodedPath.trimEnd('/')) return null
        link.queryParameter("c") ?: link.queryParameter("code") ?: return null
    } else text
    return code.replace(Regex("[\\s-]"), "").uppercase().takeIf { it.matches(Regex("[A-Z0-9]{10}")) }
}

/** Parses a sync code from a deep-link URI (shoppinglist://...?c= or https://.../?c=). */
fun parseSyncCode(uriString: String?): String? {
    if (uriString.isNullOrBlank()) return null
    return runCatching {
        val uri = android.net.Uri.parse(uriString)
        (uri.getQueryParameter("c") ?: uri.getQueryParameter("code"))?.trim()?.uppercase()
    }.getOrNull()
}

/** Parses an optional custom server override from a deep link. */
fun parseServerOverride(uriString: String?): String? {
    if (uriString.isNullOrBlank()) return null
    return runCatching { android.net.Uri.parse(uriString).getQueryParameter("server")?.trim() }.getOrNull()
}

/**
 * Parses a share/admin token from a `/s/<token>` link (https://host/s/<token>
 * or shoppinglist://.../s/<token>). Returns null when there is no /s/ segment.
 */
fun parseShareToken(uriString: String?): String? {
    if (uriString.isNullOrBlank()) return null
    return runCatching {
        val uri = android.net.Uri.parse(uriString)
        val segs = uri.pathSegments ?: emptyList()
        val i = segs.indexOf("s")
        when {
            i >= 0 && i + 1 < segs.size -> segs[i + 1].trim().ifBlank { null }
            uri.host == "s" && segs.isNotEmpty() -> segs[0].trim().ifBlank { null } // shoppinglist://s/<token>
            else -> null
        }
    }.getOrNull()
}
