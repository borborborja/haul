# Haul for Android and Wear OS

The Android app works locally and with a [self-hosted Haul server](../backend/DEPLOY.md). The Wear OS companion automatically uses the lists and shopping preferences on your paired phone.

## Start a list

1. On the phone, enter the URL of your Haul server or choose local mode. You can connect later in Settings.
2. Enter a product and press the keyboard action. Try `2 kg apples # green`. Use the clipboard button to review up to 100 lines before saving. Undo restores the previous quantities and notes.
3. New lists stay on your device even after you sign in. To sync one, tap **Share → Turn on sync**. Check the server and account before confirming. Haul keeps a copy here and uploads the list, notes, history and custom catalog. Cancelling leaves the list local.
4. The list starts private. After sync finishes, share a code or QR with someone on the same server, or open **Members** to invite an administrator. They accept the invitation in Haul. An admin link grants admin access to anyone who has it. Only the owner can create, change or revoke a public link.
5. To join someone else’s list, choose **Join another list**. Your previous list remains in the list switcher. To stop syncing, use **Disconnect** in Settings. You keep a local copy. The server list and its existing links stay unchanged. Syncing the copy again creates a separate list.
6. On a connected list, check the cloud button for unsent changes and retry. Room stores pending work through offline restarts. On reconnection, a check-off can merge with someone else’s edit to a note. For edits to the same field, the server accepts the last write.

## Wear OS

Install the phone APK on Android 7+ and the Wear OS APK on a paired watch running Wear OS 3+ with Google Play services. Use matching signed builds from the [same release](https://github.com/borborborja/haul/releases/latest). Open Haul on the phone and then the watch.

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
