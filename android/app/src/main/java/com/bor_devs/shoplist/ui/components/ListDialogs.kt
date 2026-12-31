package com.bor_devs.shoplist.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bor_devs.shoplist.data.remote.PbException
import com.bor_devs.shoplist.data.repo.RemovalPlan
import com.bor_devs.shoplist.domain.SavedList
import com.bor_devs.shoplist.ui.i18n.ListStrings
import com.bor_devs.shoplist.ui.i18n.LocalStrings
import com.bor_devs.shoplist.ui.i18n.listStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val listEmojis = listOf("🛒", "🏠", "🧺", "🥕", "🍎", "🍞", "🥗", "🍝", "🍕", "🧼", "🐾", "💊", "🎉", "🎁", "🏖️", "💼", "🎄", "🐣", "🏡", "☕")

@Composable
internal fun EmojiChoice(emoji: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(46.dp).clip(shape)
            .background(if (selected) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.45f))
            .then(if (selected) Modifier.border(2.dp, colors.primary, shape) else Modifier)
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(emoji, fontSize = 21.sp) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditListDialog(
    list: SavedList,
    onSave: suspend (String?, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalStrings.current
    val labels = listStrings()
    var name by remember { mutableStateOf(list.name.orEmpty()) }
    var emoji by remember { mutableStateOf(list.emoji) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(labels.edit) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { if (it.length <= 120) name = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), enabled = !saving,
                    label = { Text(t.enterListName.trimEnd(':')) }, placeholder = { Text(t.myList) },
                    leadingIcon = { Text(emoji, fontSize = 23.sp) },
                )
                Text(labels.emoji, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listEmojis + list.emoji).distinct().forEach { icon ->
                        EmojiChoice(icon, emoji == icon) { emoji = icon }
                    }
                }
                if (!list.deviceOnly) Text(labels.sharedEdit, style = MaterialTheme.typography.bodyMedium)
                if (failed) Text(labels.changed, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = !saving, onClick = {
                saving = true
                scope.launch {
                    try {
                        onSave(name.trim().ifBlank { null }, emoji)
                        onDismiss()
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        failed = true
                    } finally { saving = false }
                }
            }) { Text(t.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text(t.cancel) } },
    )
}

private fun ListStrings.notice(error: Throwable, confirming: Boolean) = when ((error as? PbException)?.status) {
    426 -> upgrade
    401, 403, 409 -> changed
    else -> if (confirming) failed else checkFailed
}

@Composable
internal fun RemoveListDialog(
    list: SavedList,
    last: Boolean,
    prepare: suspend () -> RemovalPlan,
    onRemove: suspend (RemovalPlan, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalStrings.current
    val labels = listStrings()
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var plan by remember { mutableStateOf<RemovalPlan?>(null) }
    var everyone by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt) {
        try {
            plan = prepare()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = labels.notice(e, false)
        }
    }

    val action = plan
    val global = action?.canDeleteEveryone == true && everyone
    val name = list.name?.takeIf { it.isNotBlank() } ?: t.myList
    AlertDialog(
        onDismissRequest = { if (!removing) onDismiss() },
        title = { Text(labels.title.replace("{name}", name), maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    error != null -> Text(error.orEmpty(), color = colors.error)
                    action == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(labels.checking)
                    }
                    else -> {
                        if (action.local) Text(labels.local)
                        else {
                            if (!global) {
                                Text(when {
                                    action.access == null -> labels.revoked
                                    action.account -> labels.account
                                    else -> labels.session
                                })
                                if (action.access?.role == "owner") Text(labels.transfer, style = MaterialTheme.typography.bodyMedium)
                                if (action.pending) Text(labels.pending, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (action.canDeleteEveryone) {
                                val shape = RoundedCornerShape(14.dp)
                                Row(
                                    Modifier.fillMaxWidth().clip(shape)
                                        .background(if (global) colors.errorContainer else colors.surfaceVariant)
                                        .toggleable(everyone, enabled = !removing, role = Role.Checkbox, onValueChange = { everyone = it })
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Checkbox(checked = everyone, onCheckedChange = null)
                                    Text(labels.all, style = MaterialTheme.typography.titleSmall,
                                        color = if (global) colors.onErrorContainer else colors.onSurfaceVariant)
                                }
                                if (global) Text(labels.warning, color = colors.error)
                            }
                        }
                        if (last) Text(labels.last, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            if (error != null) {
                TextButton(onClick = { plan = null; everyone = false; error = null; attempt++ }) { Text(labels.retry) }
            } else if (action != null) {
                val label = when {
                    action.local -> t.delete
                    global -> labels.all
                    action.access == null -> labels.copy
                    action.account -> labels.me
                    else -> labels.leave
                }
                Button(
                    colors = if (global || action.local) ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)
                        else ButtonDefaults.buttonColors(),
                    enabled = !removing,
                    onClick = {
                        if (removing) return@Button
                        removing = true
                        scope.launch {
                            try {
                                onRemove(action, global)
                                onDismiss()
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                error = labels.notice(e, true)
                            } finally { removing = false }
                        }
                    },
                ) {
                    if (removing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Text(label)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !removing) { Text(t.cancel) } },
    )
}
