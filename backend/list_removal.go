package main

import (
	"database/sql"
	"errors"
	"net/http"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
)

type directoryEntry struct {
	ID           string `db:"id" json:"id"`
	MembershipID string `db:"membership_id" json:"membershipId"`
	Role         string `db:"role" json:"role"`
	Name         string `db:"name" json:"name"`
	Emoji        string `db:"emoji" json:"emoji"`
}

type listDirectory struct {
	UserID  string           `json:"userId"`
	Lists   []directoryEntry `json:"lists"`
	Removed []string         `json:"removed"`
}

// GET /api/shoplist/lists/mine. Snapshot permissions and explicit removals
// together. A missing row on its own is never a request to discard local data.
// Public guests may leave, but cannot recover link secrets or list metadata.
func myLists(e *core.RequestEvent) error {
	out := listDirectory{UserID: e.Auth.Id, Lists: []directoryEntry{}, Removed: []string{}}
	e.Response.Header().Set("Cache-Control", "private, no-store")
	err := e.App.RunInTransaction(func(tx core.App) error {
		params := dbx.Params{"user": out.UserID}
		err := tx.DB().NewQuery(`SELECT l.id, m.id AS membership_id,
                CASE WHEN l.owner = m.user THEN 'owner' ELSE 'admin' END AS role,
                CASE WHEN json_type(l.data, '$.listName') IS NOT NULL
                     THEN COALESCE(json_extract(l.data, '$.listName'), '')
                     WHEN l.name = 'Shopping list' THEN '' ELSE l.name END AS name,
                COALESCE(json_extract(l.data, '$.emoji'), '') AS emoji
            FROM list_members m JOIN shopping_lists l ON l.id = m.list
            WHERE m.user = {:user} AND m.role IN ('owner','editor')
            ORDER BY m.created, m.id`).Bind(params).All(&out.Lists)
		if err != nil {
			return err
		}
		var guests []directoryEntry
		if err = tx.DB().NewQuery(`SELECT g.list AS id, g.id AS membership_id, 'guest' AS role
            FROM list_guests g WHERE g.user = {:user} AND NOT EXISTS (
                SELECT 1 FROM list_members m WHERE m.list = g.list AND m.user = g.user
            )`).Bind(params).All(&guests); err != nil {
			return err
		}
		out.Lists = append(out.Lists, guests...)
		return tx.DB().NewQuery("SELECT list_id FROM _haul_list_removals WHERE user_id = {:user}").Bind(params).Column(&out.Removed)
	})
	if err != nil {
		return err
	}
	return e.JSON(http.StatusOK, out)
}

// POST /api/shoplist/lists/{id}/remove. Never infer a destructive scope from
// the number of people left. A stale dialog cannot act on a new membership.
func removeList(e *core.RequestEvent) error {
	id, user := e.Request.PathValue("id"), e.Auth.Id
	var request struct {
		Scope        string `json:"scope"`
		MembershipID string `json:"membershipId"`
	}
	if err := e.BindBody(&request); err != nil || (request.Scope != "me" && request.Scope != "everyone") || request.MembershipID == "" {
		return apis.NewBadRequestError("Choose whose list to remove.", nil)
	}
	err := e.App.RunInTransaction(func(tx core.App) error {
		params := dbx.Params{"list": id, "user": user}
		member, err := tx.FindFirstRecordByFilter("list_members", "list = {:list} && user = {:user}", params)
		if err != nil && !errors.Is(err, sql.ErrNoRows) {
			return err
		}
		guest, err := tx.FindFirstRecordByFilter("list_guests", "list = {:list} && user = {:user}", params)
		if err != nil && !errors.Is(err, sql.ErrNoRows) {
			return err
		}
		access := member
		if access == nil {
			access = guest
		}
		if access == nil {
			return apis.NewForbiddenError("List access required.", nil)
		}
		if access.Id != request.MembershipID {
			return apis.NewApiError(http.StatusConflict, "List access has changed. Check it again.", nil)
		}
		list, err := tx.FindRecordById("shopping_lists", id)
		if err != nil {
			return err
		}
		if request.Scope == "everyone" {
			if member == nil || !(member.GetString("role") == "editor" || member.GetString("role") == "owner" && list.GetString("owner") == user) {
				return apis.NewForbiddenError("Only list administrators can delete a list for everyone.", nil)
			}
			// Record the recipients before PocketBase cascades members,
			// guests, invites, items and the per-list catalog.
			if _, err := tx.DB().NewQuery(`INSERT OR IGNORE INTO _haul_list_removals(user_id, list_id)
                SELECT user, list FROM list_members WHERE list = {:list}
                UNION SELECT user, list FROM list_guests WHERE list = {:list}`).Bind(dbx.Params{"list": id}).Execute(); err != nil {
				return err
			}
			return tx.Delete(list)
		}

		if member != nil && list.GetString("owner") == user {
			// Prefer a recoverable account to a device-only admin. Preserve
			// all existing links, even when only public guests remain.
			var next string
			err = tx.DB().NewQuery(`SELECT m.id FROM list_members m JOIN users u ON u.id = m.user
                WHERE m.list = {:list} AND m.user != {:user} AND m.role = 'editor'
                ORDER BY (u.account_type = 'account') DESC, m.created, m.id LIMIT 1`).Bind(params).Row(&next)
			if err != nil && !errors.Is(err, sql.ErrNoRows) {
				return err
			}
			list.Set("owner", "")
			if next != "" {
				successor, err := tx.FindRecordById("list_members", next)
				if err != nil {
					return err
				}
				successor.Set("role", "owner")
				if err := tx.Save(successor); err != nil {
					return err
				}
				list.Set("owner", successor.GetString("user"))
			}
			if err := tx.Save(list); err != nil {
				return err
			}
		}
		if member != nil {
			if err := tx.Delete(member); err != nil {
				return err
			}
		}
		if guest != nil {
			if err := tx.Delete(guest); err != nil {
				return err
			}
		}
		pending, err := tx.FindRecordsByFilter("list_invites", "list = {:list} && user = {:user}", "", 0, 0, params)
		if err != nil {
			return err
		}
		for _, inv := range pending {
			if err := tx.Delete(inv); err != nil {
				return err
			}
		}
		_, err = tx.DB().NewQuery("INSERT OR IGNORE INTO _haul_list_removals(user_id,list_id) VALUES ({:user},{:list})").Bind(params).Execute()
		return err
	})
	if err != nil {
		return err
	}
	return e.JSON(http.StatusOK, map[string]string{"id": id, "scope": request.Scope, "userId": user})
}

// joinAsAdmin is only called after validating an invitation code, an admin
// link or an invitation addressed to this user. A public link never calls it.
func joinAsAdmin(app core.App, listID, userID string) error {
	return app.RunInTransaction(func(tx core.App) error {
		list, err := tx.FindRecordById("shopping_lists", listID)
		if err != nil {
			return err
		}
		params := dbx.Params{"list": listID, "user": userID}
		member, err := tx.FindFirstRecordByFilter("list_members", "list = {:list} && user = {:user}", params)
		if err != nil && !errors.Is(err, sql.ErrNoRows) {
			return err
		}
		if member == nil {
			col, err := tx.FindCollectionByNameOrId("list_members")
			if err != nil {
				return err
			}
			member = core.NewRecord(col)
			member.Set("list", listID)
			member.Set("user", userID)
			member.Set("role", "editor")
			if list.GetString("owner") == "" {
				list.Set("owner", userID)
				if err := tx.Save(list); err != nil {
					return err
				}
			}
			if list.GetString("owner") == userID {
				member.Set("role", "owner")
			}
			if err := tx.Save(member); err != nil {
				return err
			}
		}
		guest, err := tx.FindFirstRecordByFilter("list_guests", "list = {:list} && user = {:user}", params)
		if errors.Is(err, sql.ErrNoRows) {
			return nil
		}
		if err != nil {
			return err
		}
		return tx.Delete(guest)
	})
}
