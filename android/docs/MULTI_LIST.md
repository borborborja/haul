# Saved lists and sharing

The list title opens the switcher. Keeping it separate from Plan and Shop leaves
room for long names and for the sharing control. The watch has a labelled
**Change list** button. See the [user guide](../README.md) for both devices.

## Where each list lives

[SavedList](../app/src/main/java/com/bor_devs/shoplist/domain/MultiList.kt) has
a stable device ID. DataStore holds the directory, active ID and snapshots of
inactive lists. Room holds the active purchases, custom catalog and hidden
products. When the active list changes, ShopRepository stops the old connection
and swaps the snapshots under the list lock. The old single-list sync fields
mirror the active saved list for compatibility.

| State | What the user can do |
| --- | --- |
| Local | Edit on the device. Configure a server if needed, then confirm **Turn on sync** for this list and account. |
| Creating | Continue shopping. A second tap cannot create a second list. A failed request leaves the local contents available. |
| Linked | Queue edits offline. Only linked lists show outstanding writes. The count includes catalog changes, deletions and list metadata. |
| Ready | After a successful read and upload, members can manage invitations. Only the owner can manage the public link. |
| Access lost | Check the account, retry, or keep an independent local copy. |
| Public guest | Use the permissions granted by the public link. A public token is separate from the invitation code. |

Signing in recovers memberships without uploading local lists. Only the
confirmation creates a server list. A legacy code without an ID reconnects
to its original list. Joining an invitation opens a separate entry or an
existing membership and preserves the previous list.

Disconnecting keeps purchases, quantities, notes, history and catalog choices.
A [local copy](../app/src/main/java/com/bor_devs/shoplist/data/sync/LocalListCopy.kt)
gets fresh identities and references so that activating it later creates an
independent list. Disconnecting leaves the original server list and links intact.

## Wear OS

The phone sends the active list and saved previews through the Data Layer.
A switch includes the previous and requested device IDs. The phone verifies
the previous ID under the list lock before switching. Without the phone,
saved previews are read-only. Display preferences live on the watch, so
changing row density, notes, order or bought-item placement never edits the
phone's data or preferences.
