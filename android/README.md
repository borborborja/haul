# Haul for Android and Wear OS

The Android app works locally and with a [self-hosted Haul server](../backend/DEPLOY.md). The Wear OS companion automatically uses the lists and shopping preferences on your paired phone.

## Start a list

1. On the phone, enter the URL of your Haul server or choose local mode. You can connect later in Settings.
2. Enter a product and press the keyboard action. Try `2 kg apples # green`. Use the clipboard button to review up to 100 lines before saving. Undo restores the previous quantities and notes.
3. New lists stay on your device even after you sign in. To sync one, tap **Share → Turn on sync**. Check the server and account before confirming. Haul keeps a copy here and uploads the list, notes, history and custom catalog. Cancelling leaves the list local.
4. The list starts private. After sync finishes, share a code or QR with someone on the same server, or open **Members** to invite an administrator. They accept the invitation in Haul. An admin link grants admin access to anyone who has it. Only the owner can create, change or revoke a public link.
5. To join someone else’s list, choose **Join another list**. Your previous list remains in the list switcher. To stop syncing, use **Disconnect** in Settings. You keep a local copy. The server list and its existing links stay unchanged. Syncing the copy again creates a separate list.
6. On a connected list, check the cloud button for unsent changes and retry. Room stores pending work through offline restarts. On reconnection, a check-off can merge with someone else’s edit to a note. For edits to the same field, the server accepts the last write.

## Edit or remove a list

Tap the title to open **My lists**. Tap any editable list’s emoji or pencil, select a new emoji, edit the name if needed and save. You can edit an inactive list without switching to it. Haul keeps offline edits and syncs them when it reconnects.

Tap the bin next to the list to review what will happen before confirming.

- A local list is deleted on this device. Removing the last list creates an empty local list.
- **Remove from my account** leaves the list on all your devices. Other members keep their access and existing links still work. If the owner leaves, another administrator takes over when available. Device-only sessions leave just that session.
- Administrators can tick **Delete for everyone**. This permanently deletes the shared list and its items and revokes its links and invitations. The checkbox starts unchecked.
- Removing a synced list requires a connection and Haul server **1.18 or later**. Without confirmation, the app keeps your copy. To return to a list you left, accept a fresh invitation or explicitly use a valid code or link.

## Product labels

In **Settings → Other → View options**, turn off **Show who added each item**. This hides “Added by…” in all product layouts, including history. “Bought by…” remains visible. The preference is local to the device and never changes the list or another shopper’s settings.

## Android home screen

<p>
  <img src="../assets/widget-ca.png" width="310" alt="Haul Shop widget with a shopping list and the purchase count" />
  <img src="wear/src/main/res/drawable-ca-round-nodpi/tile_preview.png" width="215" alt="Haul Wear OS tile showing quantities and page controls" />
</p>

Long-press a free space on the home screen and choose **Widgets → Haul**. Pick a widget, then choose **Active list** or pin one saved list.

- **Haul · Shop** shows what you still need. Tap an item to buy it. Tap the count or **Bought**, then a product, to put it back on the list.
- **Haul · Checklist** keeps pending and bought items together. Tap a row to check or uncheck it.
- **Haul · Progress** shows the count and progress bar. Tap it to open the list in Haul.

Scroll through products and use the page buttons on long lists. When following the active list, tap its name to choose another list. Changing the active list also changes it on the phone and watch. A pinned widget keeps its own list. If it is inactive, tap **Make active on phone** before editing. Read-only links stay read-only.

## Wear OS

Install the phone APK on Android 7+ and the Wear OS APK on a paired watch running Wear OS 3+ with Google Play services. Use matching signed builds from the [same release](https://github.com/borborborja/haul/releases/latest). Open Haul on the phone and then the watch.

- **Add a tile.** Swipe from the watch face to the tiles, long-press a tile and tap **+**. Choose **Haul · Shopping list**. Tap a product to buy it, use the arrows to change pages, or tap the count to see and undo purchases. Tap the list name to switch lists on both devices. The tile uses the watch’s note and sorting options. It shows a saved list when the phone is unavailable and waits for phone confirmation before changing a product.
- **Set up once on the phone.** Choose local mode or sign in to your server, then create or join lists. The watch finds the paired phone and uses Haul’s language, product order and preference for showing bought items inline. The phone keeps your account, server address and invite codes.
- **Switch lists.** Tap **Change list** at the top of the watch. The picker shows each saved list and its last known progress. A list that has never been opened on the phone may need to load first. Selecting it opens it on both devices. Opening a list on the phone updates the watch too.
- **Adjust the view.** Tap the sliders beside **Change list** or scroll down to **List display**. Choose compact rows, notes, A–Z order and how to show bought items. You can follow the phone, keep them in place, move them to the end or hide them. **Show bought** lets you undo a purchase. The watch remembers these preferences independently. **Reset view** restores the defaults.
- **Shop together.** Tap a product to buy it or tap it again to return it. The watch shows quantities and short notes, waits for confirmation from the phone and respects read-only links. The phone handles server updates.
- **When disconnected.** If the phone is unavailable, you can still browse saved copies in read-only mode. Once connected, the watch follows the phone’s current list. If only the server is down, the phone queues changes to your own lists. Guest links need the server for edits.

If no lists appear, make sure your watch is paired, open Haul once on the phone, then tap **Try again** on the watch. A phone running 1.14 can only share the active list.

## Development

Use JDK 17, Android SDK 35 and the Gradle wrapper in this directory.

```bash
./gradlew :app:assembleDebug :wear:assembleDebug
./gradlew :app:testDebugUnitTest :wear:testDebugUnitTest
./gradlew :app:lintDebug :wear:lintDebug
# Run each suite with only its respective disposable emulator connected.
# The Wear OS suite uses Google Play services to round-trip two large lists.
./gradlew :app:connectedDebugAndroidTest
./gradlew :wear:connectedDebugAndroidTest
```

The two modules share the application ID `com.bor_devs.shoplist`, a signing certificate and the Data Layer protocol in `shared/src/main/kotlin`. Release signing reads the untracked `app/keystore.properties`. Use separate test devices for debug builds unless they are signed with your release key.

Starting with 1.16.0, the watch uses the same version name and a version code one higher than the phone. Publish the two signed APKs together so F-Droid can index both devices under one application ID.

The phone uses Jetpack Compose, Hilt, Room and DataStore. `ShopRepository` coordinates a per-list write queue, PocketBase SSE subscriptions, incremental reads and the full-read fallback for older servers. The phone publishes one Data Layer item containing the active list and a directory with saved copies. Large payloads use compressed assets. The watch sends the previous and requested list IDs for a switch, or the list ID, item ID and desired state for a purchase. The phone validates the active list under the same lock used by its own UI.

## License

MIT © bor_devs
