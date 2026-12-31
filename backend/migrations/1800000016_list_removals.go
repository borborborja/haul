package migrations

import (
	"errors"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	m "github.com/pocketbase/pocketbase/migrations"
)

// An explicit removal is different from e.g. a failed membership query or
// logging in to another account. Keep only the two IDs until the next join.
func init() {
	m.Register(func(app core.App) error {
		if err := requireListOwner(app, false); err != nil {
			return err
		}
		for _, statement := range []string{
			`CREATE TABLE _haul_list_removals (
                user_id TEXT NOT NULL, list_id TEXT NOT NULL,
                PRIMARY KEY (user_id, list_id)
            ) WITHOUT ROWID`,
			`CREATE TRIGGER haul_member_rejoined AFTER INSERT ON list_members BEGIN
                DELETE FROM _haul_list_removals WHERE user_id = NEW.user AND list_id = NEW.list;
            END`,
			`CREATE TRIGGER haul_guest_rejoined AFTER INSERT ON list_guests BEGIN
                DELETE FROM _haul_list_removals WHERE user_id = NEW.user AND list_id = NEW.list;
            END`,
			`CREATE TRIGGER haul_forget_removed_lists AFTER DELETE ON users BEGIN
                DELETE FROM _haul_list_removals WHERE user_id = OLD.id;
            END`,
		} {
			if _, err := app.DB().NewQuery(statement).Execute(); err != nil {
				return err
			}
		}
		return nil
	}, func(app core.App) error {
		// Never invent an owner or erase another person's list on rollback.
		n, err := app.CountRecords("shopping_lists", dbx.HashExp{"owner": ""})
		if err != nil {
			return err
		}
		if n > 0 {
			return errors.New("assign an owner to lists without an administrator before rolling back")
		}
		for _, statement := range []string{
			"DROP TRIGGER IF EXISTS haul_member_rejoined",
			"DROP TRIGGER IF EXISTS haul_guest_rejoined",
			"DROP TRIGGER IF EXISTS haul_forget_removed_lists",
			"DROP TABLE IF EXISTS _haul_list_removals",
		} {
			if _, err := app.DB().NewQuery(statement).Execute(); err != nil {
				return err
			}
		}
		return requireListOwner(app, true)
	})
}

// The last administrator can leave without invalidating public links.
// No public guest is ever promoted to owner.
func requireListOwner(app core.App, required bool) error {
	lists, err := app.FindCollectionByNameOrId("shopping_lists")
	if err != nil {
		return err
	}
	owner, ok := lists.Fields.GetByName("owner").(*core.RelationField)
	if !ok {
		return errors.New("shopping_lists.owner relation missing")
	}
	owner.Required = required
	return app.Save(lists)
}
