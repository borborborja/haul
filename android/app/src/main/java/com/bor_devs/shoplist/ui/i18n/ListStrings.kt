package com.bor_devs.shoplist.ui.i18n

import androidx.compose.runtime.Composable
import com.bor_devs.shoplist.domain.Lang

internal data class ListStrings(
    val edit: String = "Edit list",
    val emoji: String = "List emoji",
    val remove: String = "Remove list",
    val title: String = "Remove “{name}”?",
    val local: String = "This list is only on this device. Its products and notes will be deleted permanently.",
    val account: String = "The list will be removed from your account on all your devices. Other members will still see it.",
    val session: String = "This device will leave the list. Other members will still see it.",
    val transfer: String = "If there’s another administrator, they’ll become the owner. Shared links will keep working.",
    val revoked: String = "You no longer have access to this list. Only the copy on this device will be deleted.",
    val pending: String = "Unsynced changes will be lost.",
    val all: String = "Delete for everyone",
    val warning: String = "Everyone will lose the list, its products and notes. All links and invitations will stop working. This cannot be undone.",
    val me: String = "Remove from my account",
    val leave: String = "Leave list",
    val copy: String = "Delete this copy",
    val last: String = "You’ll get a new, empty local list.",
    val checking: String = "Checking your access…",
    val failed: String = "Couldn’t confirm the removal. Check your connection and try again.",
    val checkFailed: String = "Couldn’t verify access. Check your connection and try again.",
    val upgrade: String = "Update the Haul server to 1.18 or later to remove synced lists.",
    val changed: String = "Your account or access has changed. Check your session and try again.",
    val retry: String = "Try again",
    val sharedEdit: String = "Other members will see your changes when the list syncs.",
)

private val english = ListStrings()
private val catalan = ListStrings(
    edit = "Edita la llista",
    emoji = "Emoji de la llista",
    remove = "Elimina la llista",
    title = "Vols eliminar «{name}»?",
    local = "Aquesta llista només és en aquest dispositiu. Se n’esborraran els productes i les notes. No es pot desfer.",
    account = "La llista s’eliminarà del teu compte a tots els dispositius. Els altres membres la continuaran veient.",
    session = "Aquest dispositiu sortirà de la llista. Els altres membres la continuaran veient.",
    transfer = "Si hi ha un altre administrador, passarà a ser el propietari. Els enllaços compartits continuaran funcionant.",
    revoked = "Ja no tens accés a aquesta llista. Només se n’esborrarà la còpia d’aquest dispositiu.",
    pending = "Es perdran els canvis pendents de sincronitzar.",
    all = "Esborra per a tothom",
    warning = "Tothom perdrà la llista, els productes i les notes. Tots els enllaços i les invitacions deixaran de funcionar. No es pot desfer.",
    me = "Treu-la del meu compte",
    leave = "Surt de la llista",
    copy = "Esborra aquesta còpia",
    last = "Es crearà una llista local buida.",
    checking = "S’estan comprovant els permisos…",
    failed = "No s’ha pogut confirmar l’eliminació. Comprova la connexió i torna-ho a provar.",
    checkFailed = "No s’han pogut comprovar els permisos. Comprova la connexió i torna-ho a provar.",
    upgrade = "Cal actualitzar el servidor de Haul a la versió 1.18 o posterior per eliminar llistes sincronitzades.",
    changed = "El compte o els permisos han canviat. Revisa la sessió i torna-ho a provar.",
    retry = "Torna-ho a provar",
    sharedEdit = "Els altres membres veuran els canvis quan se sincronitzi la llista.",
)
private val spanish = ListStrings(
    edit = "Editar lista",
    emoji = "Emoji de la lista",
    remove = "Eliminar lista",
    title = "¿Eliminar «{name}»?",
    local = "Esta lista solo está en este dispositivo. Se borrarán sus productos y notas. No se puede deshacer.",
    account = "La lista se eliminará de tu cuenta en todos tus dispositivos. Los demás miembros seguirán viéndola.",
    session = "Este dispositivo saldrá de la lista. Los demás miembros seguirán viéndola.",
    transfer = "Si hay otro administrador, pasará a ser el propietario. Los enlaces compartidos seguirán funcionando.",
    revoked = "Ya no tienes acceso a esta lista. Solo se borrará la copia de este dispositivo.",
    pending = "Se perderán los cambios pendientes de sincronizar.",
    all = "Borrar para todos",
    warning = "Todos perderán la lista, los productos y las notas. Los enlaces y las invitaciones dejarán de funcionar. No se puede deshacer.",
    me = "Quitar de mi cuenta",
    leave = "Salir de la lista",
    copy = "Borrar esta copia",
    last = "Se creará una lista local vacía.",
    checking = "Comprobando los permisos…",
    failed = "No se ha podido confirmar la eliminación. Comprueba la conexión e inténtalo de nuevo.",
    checkFailed = "No se han podido comprobar los permisos. Comprueba la conexión e inténtalo de nuevo.",
    upgrade = "Actualiza el servidor de Haul a la versión 1.18 o posterior para eliminar listas sincronizadas.",
    changed = "La cuenta o los permisos han cambiado. Revisa la sesión e inténtalo de nuevo.",
    retry = "Volver a intentar",
    sharedEdit = "Los demás miembros verán los cambios cuando se sincronice la lista.",
)

@Composable
internal fun listStrings() = when (LocalAppLang.current) {
    Lang.CA -> catalan
    Lang.ES -> spanish
    else -> english
}
