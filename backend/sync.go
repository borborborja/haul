package main

import (
	"database/sql"
	"errors"
	"net/http"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
)

type listChanges struct {
	Cursor  string                    `json:"cursor"`
	Full    bool                      `json:"full"`
	List    map[string]any            `json:"list"`
	Items   []*core.Record            `json:"items"`
	Deleted []string                  `json:"deleted"`
	Catalog map[string][]*core.Record `json:"catalog,omitempty"`
}

// GET /api/shoplist/lists/{id}/sync?since=<opaque cursor>
// Only a member can resolve the cursor. A missing, foreign, or expired cursor
// returns a complete snapshot. The snapshot and cursor share a DB transaction
// so concurrent writes are either included here or visible in the next delta.
func syncList(e *core.RequestEvent) error {
	id := e.Request.PathValue("id")
	since := e.Request.URL.Query().Get("since")
	e.Response.Header().Set("Cache-Control", "private, no-store")
	out := listChanges{Items: []*core.Record{}, Deleted: []string{}}
	err := e.App.RunInTransaction(func(tx core.App) error {
		_, err := tx.FindFirstRecordByFilter("list_members", "list = {:list} && user = {:user}",
			dbx.Params{"list": id, "user": e.Auth.Id})
		if errors.Is(err, sql.ErrNoRows) {
			return apis.NewForbiddenError("List membership required.", nil)
		}
		if err != nil {
			return err
		}
		list, err := tx.FindRecordById("shopping_lists", id)
		if err != nil {
			return err
		}
		// Never export share/admin tokens or the last editor's email. The
		// owner can recover their existing invite on another signed-in device.
		out.List = map[string]any{"id": id, "name": list.GetString("name"), "data": list.Get("data"), "updated": list.GetString("updated")}
		if list.GetString("owner") == e.Auth.Id {
			out.List["invite_code"] = list.GetString("invite_code")
		}
		err = tx.DB().NewQuery("SELECT cursor FROM _haul_changes WHERE list_id = {:id} ORDER BY seq DESC LIMIT 1").
			Bind(dbx.Params{"id": id}).Row(&out.Cursor)
		if err != nil {
			return err
		}
		if since == out.Cursor {
			return nil
		}

		var changes []struct {
			Cursor string `db:"cursor"`
			ItemID string `db:"item_id"`
		}
		if len(since) == 32 {
			err = tx.DB().NewQuery(`SELECT cursor, item_id FROM _haul_changes
                WHERE list_id = {:id} AND seq >= (
                    SELECT seq FROM _haul_changes WHERE list_id = {:id} AND cursor = {:cursor}
                ) ORDER BY seq`).Bind(dbx.Params{"id": id, "cursor": since}).All(&changes)
			if err != nil {
				return err
			}
		}
		out.Full = len(changes) == 0
		loadCatalog := out.Full
		ids := make([]any, 0, len(changes))
		changed := make(map[string]bool, len(changes))
		for _, change := range changes {
			if change.Cursor == since {
				continue
			}
			if change.ItemID == "" {
				loadCatalog = true
			} else if !changed[change.ItemID] {
				ids = append(ids, change.ItemID)
				changed[change.ItemID] = true
			}
		}
		if out.Full || len(ids) > 0 {
			query := tx.RecordQuery("shopping_items").AndWhere(dbx.HashExp{"list": id}).OrderBy("created DESC", "id DESC")
			if !out.Full {
				query.AndWhere(dbx.In("id", ids...))
			}
			if err := query.All(&out.Items); err != nil {
				return err
			}
			for _, item := range out.Items {
				delete(changed, item.Id)
			}
			for id := range changed {
				out.Deleted = append(out.Deleted, id)
			}
		}
		if loadCatalog {
			out.Catalog = make(map[string][]*core.Record, 4)
			for _, name := range []string{"list_categories", "list_items", "list_disabled_products", "list_disabled_categories"} {
				rows := []*core.Record{}
				if err := tx.RecordQuery(name).AndWhere(dbx.HashExp{"list": id}).OrderBy("created", "id").All(&rows); err != nil {
					return err
				}
				out.Catalog[name] = rows
			}
		}
		return nil
	})
	if err != nil {
		return err
	}
	return e.JSON(http.StatusOK, out)
}
