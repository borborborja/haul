package com.bor_devs.shoplist.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.filled.Edit
import com.bor_devs.shoplist.ui.i18n.listStrings
import com.bor_devs.shoplist.data.prefs.ListScope
import com.bor_devs.shoplist.data.repo.RemovalPlan
import androidx.compose.runtime.key
import androidx.compose.ui.text.style.TextOverflow
import com.bor_devs.shoplist.ui.i18n.sharingStrings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bor_devs.shoplist.domain.SavedList
import com.bor_devs.shoplist.ui.i18n.LocalStrings

private val Mint = Color(0xFF10B981)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListSwitcherSheet(
    lists: List<SavedList>,
    activeListId: String,
    counts: Map<String, Pair<Int, Int>>,
    onSwitch: (String) -> Unit,
    onCreate: (String, String) -> Unit,
    server: String,
    userId: String?,
    onPrepareRemoval: suspend (ListScope) -> RemovalPlan,
    onDelete: suspend (RemovalPlan, Boolean) -> Unit,
    onJoinByCode: () -> Unit,
    onEdit: suspend (ListScope, SavedList, String?, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val labels = listStrings()
    var removing by remember(server, userId) { mutableStateOf<SavedList?>(null) }
    var editing by remember(server, userId) { mutableStateOf<SavedList?>(null) }
    fun present(list: SavedList) = lists.any { it.id == list.id && it.recordId == list.recordId && it.deviceOnly == list.deviceOnly }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newEmoji by remember { mutableStateOf("🛒") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        removing?.takeIf(::present)?.let { list ->
            val target = ListScope(server, userId, list.id, list.recordId)
            key(target) {
                val last = lists.all { it.id == list.id || !list.deviceOnly && !it.deviceOnly &&
                    list.recordId != null && it.recordId == list.recordId }
                RemoveListDialog(list, last, { onPrepareRemoval(target) }, onDelete) { removing = null }
            }
        }
        editing?.takeIf(::present)?.let { list ->
            val target = ListScope(server, userId, list.id, list.recordId)
            key(target) {
                EditListDialog(list, { name, emoji -> onEdit(target, list, name, emoji) }) { editing = null }
            }
        }
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Text(
                t.myLists,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(bottom = 14.dp),
            )

            lists.forEach { l ->
                val isActive = l.id == activeListId
                val (done, total) = counts[l.id] ?: (0 to 0)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isActive) Mint.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    border = if (isActive) androidx.compose.foundation.BorderStroke(1.5.dp, Mint) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .clickable { onSwitch(l.id); onDismiss() },
                ) {
                    Row(
                        Modifier.padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val editable = l.role != "guest"
                        val name = l.name?.takeIf { it.isNotBlank() } ?: t.myList
                        Box {
                            Box(
                                Modifier.size(46.dp).clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .then(if (editable) Modifier.clickable(onClickLabel = labels.emoji) { editing = l } else Modifier),
                                contentAlignment = Alignment.Center,
                            ) { Text(l.emoji, fontSize = 21.sp) }
                            if (isActive) Box(
                                Modifier.align(Alignment.BottomEnd).size(17.dp).clip(CircleShape).background(Mint),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Check, null, tint = Color(0xFF06231A), modifier = Modifier.size(13.dp)) }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "$done / $total · ${if (l.deviceOnly) t.listLocal else t.listSynced}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (!l.deviceOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (editable) IconButton(onClick = { editing = l }) {
                            Icon(Icons.Filled.Edit, labels.edit + " · " + name, Modifier.size(19.dp))
                        }
                        IconButton(onClick = { removing = l }) {
                            Icon(Icons.Filled.Delete, labels.remove + " · " + name, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            if (creating) {
                Text(sharingStrings().newListHint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                    items(listEmojis) { e -> EmojiChoice(e, newEmoji == e) { newEmoji = e } }
                }
                OutlinedTextField(
                    value = newName,
                    onValueChange = { if (it.length <= 120) newName = it },
                    placeholder = { Text(t.listNameHint) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    keyboardActions = KeyboardActions(onDone = { onCreate(newName.trim(), newEmoji); onDismiss() }),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { creating = false }, modifier = Modifier.weight(1f)) { Text(t.cancel) }
                    Button(
                        onClick = { onCreate(newName.trim(), newEmoji); onDismiss() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Color(0xFF06231A)),
                    ) { Text(t.listCreate) }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { creating = true },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Color(0xFF06231A)),
                    ) {
                        Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(t.newList)
                    }
                    OutlinedButton(onClick = { onJoinByCode(); onDismiss() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(t.listCodeBtn)
                    }
                }
            }
        }
    }
}
