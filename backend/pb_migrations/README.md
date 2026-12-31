# Haul 1.18 · 1800000016_list_removals

PocketBase runs [the Go migration](../migrations/1800000016_list_removals.go) automatically at startup. Back up the entire `/pb_data` volume before upgrading. Keep the existing volume mounted.

## Data changes

- `shopping_lists.owner` becomes optional. Existing records keep their owners. When the owner leaves, Haul promotes the longest-standing remaining administrator with a registered account. If necessary, it falls back to the longest-standing device administrator. Membership ID breaks timestamp ties.
- If no administrator remains, the owner field stays empty. Public links keep their existing permissions. A user joining with a valid admin invitation, admin link or invitation code takes ownership. Opening a public link never grants ownership.
- The private SQLite table `_haul_list_removals` contains only a user ID and a list ID, unique as a pair. It has no PocketBase HTTP collection. A personal removal records that pair. An explicit deletion for everyone records each member and guest before cascading the list deletion. Clients discard matching linked copies only after a validated receipt or an explicit removal in their own directory.
- Triggers remove the pair when that person rejoins through `list_members` or `list_guests` and remove the user’s markers when the account is deleted. This lets a device that has been offline learn about the removal after a restart.
- The existing list name and JSON fields store the name and emoji. Partial writes preserve the other keys. No product, catalog or invitation data is copied into the directory table.

## Verification and rollback

After startup check that `GET /api/shoplist/health` advertises `supports_list_removal` and `supports_list_details`. Check the authenticated account directory at `GET /api/shoplist/lists/mine`. A successful upgrade keeps existing list memberships, item notes, quantities and pending invitations.

The reverse migration refuses to make ownership mandatory while lists without an owner exist. A rollback removes the markers. For a full recovery, stop Haul, restore the pre-upgrade backup and start the matching server version. The backup predates any changes made after the upgrade.
