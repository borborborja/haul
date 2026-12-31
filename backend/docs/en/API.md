# 📖 The API and Database Bible (ShoppingList)

This document is the definitive reference for developers who wish to integrate external applications or create alternative clients for the **ShoppingList** server.

## 🔌 Core Technologies

The server is built on **PocketBase** (v0.22+), which means it inherits all its power:
- **REST API**: Standard access via HTTP.
- **Official SDKs**: Available for JavaScript/TypeScript, Dart, Go.
- **SSE (Real-time)**: Instant synchronization via Server-Sent Events.

---

## 🔐 Security and Authentication Model

### 1. Accessing Lists (Haul 1.18)

Use a PocketBase `users` token in the `Authorization` header. A device can start with `POST /api/shoplist/guests`. Use `POST /api/shoplist/lists/join` with a ten-character invitation `code` only when the user explicitly joins. Send `restore: true` for a stored legacy code to respect a previous removal.

| Method and path | Behavior |
| --- | --- |
| `GET /api/shoplist/lists/mine` | Returns `userId`, `lists` and `removed`. Entries include `id`, `membershipId`, `role`, `name` and `emoji`. A guest entry carries no name or emoji. |
| `PATCH /api/shoplist/lists/{id}/details` | Administrators send only changed fields. An empty `name` restores the default. An `emoji` update preserves other JSON fields. |
| `POST /api/shoplist/lists/{id}/remove` | Send the current `membershipId` and an explicit `scope`. Use `me` to leave across devices. Only owners and administrators may choose `everyone` to permanently remove the list and invalidate all links. |

A successful removal returns `id`, `userId` and `scope`. Check them against the request. A stale membership returns HTTP 409. Refresh access before asking for confirmation again. Confirmed removals in `removed` refer only to linked copies on this server for this user. An absent entry or a network error does not authorize removal.

### 2. Administrative Access
To manage the global catalog or system settings, administration authentication is required:
- Collection: `site_admins` (Auth Collection).
- Authentication: Via `authWithPassword(email, password)`.

### 3. CORS Configuration
If you develop an external App (e.g., Capacitor), make sure the server has activated:
- `enable_remote_access: "true"` in the `admin_config` collection.
- The server allows `capacitor://localhost` and `http://localhost` by default.

---

## 🗃️ Database Collections

### 1. `shopping_lists` (List Management)
Each shared list in the world has a record here.

| Field | Type | Description |
| :--- | :--- | :--- |
| `id` | Record ID | Internal unique identifier. |
| `owner` | Relation | Current owner. Empty if the last administrator left. |
| `invite_code` | Hidden text | Ten-character invitation code managed by the server. |
| `data` | JSON | Optional `listName`, `emoji` and other list data. |
| `name` | Plain Text | Custom name of the list. |

### 2. `shopping_items` (List Items)
Products that are currently in the "pantry" or in the cart.

| Field | Type | Description |
| :--- | :--- | :--- |
| `list` | Relation | Link to the `shopping_lists` ID. |
| `name` | Plain Text | Product name. |
| `checked` | Bool | `true` if already in the shopping cart. |
| `in_list` | Bool | `true` if the item is active, `false` if it is "recently used". |
| `category`| Plain Text | Category key (e.g., `fruits`). |
| `note` | Plain Text | Additional notes or quantity. |

### 3. `catalog_items` (Master Dictionary)
The global catalog containing thousands of products for autocompletion and automatic categorization.

| Field | Type | Description |
| :--- | :--- | :--- |
| `name_es` | Plain Text | Name in Spanish. |
| `name_ca` | Plain Text | Name in Catalan. |
| `name_en` | Plain Text | Name in English. |
| `category`| Relation | Link to `catalog_categories`. |
| `hidden` | Bool | If `true`, it should not appear in searches. |

### 4. `catalog_categories` (Global Categories)

| Field | Type | Description |
| :--- | :--- | :--- |
| `key` | Plain Text | Unique identifier (e.g., `bakery`). |
| `icon` | Plain Text | Emoji or icon ID. |
| `color` | Plain Text | Hexadecimal CSS color. |
| `order` | Number | Supermarket aisle position (0-100). |
| `name_es/ca/en` | Plain Text | Name translations. |

---

## 📡 Real-time Synchronization (SSE)

To keep your app updated without refreshing, you must subscribe to changes:

```javascript
// Example with PocketBase JS SDK
pb.collection('shopping_items').subscribe('*', function (e) {
    console.log(e.action); // 'create', 'update', or 'delete'
    console.log(e.record); // Data of the changed record
}, {
    // Very important: Filter by the list you have open
    filter: `list = "${currentListId}"`
});
```

---

## 🛠 Request Examples (cURL)

### Get items from a list
```bash
curl -X GET "http://your-server:8090/api/collections/shopping_items/records?filter=(list='LIST_ID')&sort=-updated"
```

### Create a new item
```bash
curl -X POST "http://your-server:8090/api/collections/shopping_items/records" \
     -H "Content-Type: application/json" \
     -d '{"list": "LIST_ID", "name": "Milk", "category": "dairy", "in_list": true}'
```

### Admin Authentication (Token)
```bash
curl -X POST "http://your-server:8090/api/collections/site_admins/auth-with-password" \
     -d "identity=admin@example.com" \
     -d "password=your_password"
```

---

## 💡 Tips for Developers

1.  **Optimistic UI**: ShoppingList uses optimistic updates. Update your local interface immediately and launch the API request in the background.
2.  **Automatic Categorization**: When adding a product, search for its name in `catalog_items` to get the default category. If it doesn't exist, use `other`.
3.  **Persistence**. Store the server, user and list ID together. Honor explicit removals before recovering a list. A person can rejoin with a valid invitation.
