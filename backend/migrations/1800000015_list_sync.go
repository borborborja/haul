package migrations

import (
	"fmt"
	"strings"

	"github.com/pocketbase/pocketbase/core"
	m "github.com/pocketbase/pocketbase/migrations"
)

// Keep a bounded, server-only index of changed IDs. The triggers run in the
// writer's transaction, including batches, public links and older clients.
// An empty item_id means the list's suggestion catalog needs refreshing.
func init() {
	tables := []string{"shopping_items", "list_categories", "list_items", "list_disabled_products", "list_disabled_categories"}
	operations := []string{"INSERT", "UPDATE", "DELETE"}
	m.Register(func(app core.App) error {
		statements := []string{
			`CREATE TABLE _haul_changes (
                seq INTEGER PRIMARY KEY,
                list_id TEXT NOT NULL,
                item_id TEXT NOT NULL DEFAULT '',
                cursor TEXT NOT NULL DEFAULT (lower(hex(randomblob(16))))
            )`,
			"CREATE INDEX idx_haul_changes_list ON _haul_changes (list_id, seq)",
			"INSERT INTO _haul_changes (list_id) SELECT id FROM shopping_lists",
			`CREATE TRIGGER haul_list_start AFTER INSERT ON shopping_lists BEGIN
                INSERT INTO _haul_changes (list_id) VALUES (NEW.id);
            END`,
			`CREATE TRIGGER haul_list_end AFTER DELETE ON shopping_lists BEGIN
                DELETE FROM _haul_changes WHERE list_id = OLD.id;
            END`,
			`CREATE TRIGGER haul_trim_log AFTER INSERT ON _haul_changes BEGIN
                DELETE FROM _haul_changes WHERE list_id = NEW.list_id AND seq <= (
                    SELECT seq FROM _haul_changes WHERE list_id = NEW.list_id
                    ORDER BY seq DESC LIMIT 1 OFFSET 256
                );
            END`,
		}
		for _, table := range tables {
			for _, op := range operations {
				ref := "NEW"
				if op == "DELETE" {
					ref = "OLD"
				}
				item := "''"
				if table == "shopping_items" {
					item = ref + ".id"
				}
				// During cascade deletion the parent might already be gone.
				statements = append(statements, fmt.Sprintf(`CREATE TRIGGER haul_%s_%s AFTER %s ON %s
                    WHEN EXISTS (SELECT 1 FROM shopping_lists WHERE id = %s.list)
                    BEGIN
                        INSERT INTO _haul_changes (list_id, item_id) VALUES (%s.list, %s);
                    END`, table, strings.ToLower(op), op, table, ref, ref, item))
			}
		}
		for _, sql := range statements {
			if _, err := app.DB().NewQuery(sql).Execute(); err != nil {
				return err
			}
		}
		return nil
	}, func(app core.App) error {
		statements := []string{"DROP TRIGGER IF EXISTS haul_list_start", "DROP TRIGGER IF EXISTS haul_list_end"}
		for _, table := range tables {
			for _, op := range operations {
				statements = append(statements, "DROP TRIGGER IF EXISTS haul_"+table+"_"+strings.ToLower(op))
			}
		}
		for _, sql := range append(statements, "DROP TABLE IF EXISTS _haul_changes") {
			if _, err := app.DB().NewQuery(sql).Execute(); err != nil {
				return err
			}
		}
		return nil
	})
}
