# Haul for Android and Wear OS

The Android app works locally and with a [self-hosted Haul server](../backend/DEPLOY.md). The Wear OS companion follows the active list on a paired phone.

## Start a list

1. On the phone, enter the URL of your Haul server or choose local mode. You can connect later in Settings.
2. Enter a product and press the keyboard action. Try `2 kg apples # green`. Use the clipboard button to review up to 100 lines before saving. Undo restores the previous quantities and notes.
3. To shop together, open the cloud button and share the invitation code, link or QR. The other phone must use the same server. Confirm the invitation to open the shared list. Your previous list remains in the list switcher.
4. Check the cloud button for unsent changes and retry. Room stores pending work through offline restarts. On reconnection, a check-off can merge with someone else’s edit to a note. For edits to the same field, the server accepts the last write.

## Wear OS

Install the phone APK on Android 7+ and the Wear OS APK on a paired watch running Wear OS 3+ with Google Play services. Use matching signed builds from the [same release](https://github.com/borborborja/haul/releases/latest). Open Haul on the phone and then the watch.

The watch shows quantities, short notes and shopping progress. Tap a product to mark it bought and tap it again in the bought section to return it. The watch waits for the phone to confirm. If disconnected, it displays the last list available and offers a retry. The phone can still record changes while the server is offline.

## Development

Use JDK 17, Android SDK 35 and the Gradle wrapper in this directory.

```bash
./gradlew :app:assembleDebug :wear:assembleDebug
./gradlew :app:testDebugUnitTest :wear:testDebugUnitTest
./gradlew :app:lintDebug :wear:lintDebug
# With a disposable Android phone emulator running
./gradlew :app:connectedDebugAndroidTest
```

The two modules share the application ID `com.bor_devs.shoplist`, a signing certificate and the Data Layer protocol in `shared/src/main/kotlin`. Release signing reads the untracked `app/keystore.properties`. Use separate test devices for debug builds unless they are signed with your release key.

The phone uses Jetpack Compose, Hilt, Room and DataStore. `ShopRepository` coordinates a per-list write queue, PocketBase SSE subscriptions, incremental reads and the full-read fallback for older servers. The watch receives a snapshot of the active list and sends an item ID, list ID and desired state.

## License

MIT © bor_devs
