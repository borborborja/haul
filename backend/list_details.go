package main

import (
	"encoding/json"
	"net/http"
	"strings"
	"unicode"
	"unicode/utf8"

	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
)

// PATCH /api/shoplist/lists/{id}/details. Only patch the fields the user
// edited. In particular, changing an emoji from a background list must not
// undo a newer name or overwrite any other client's data.
func editListDetails(e *core.RequestEvent) error {
	id := e.Request.PathValue("id")
	var request struct {
		Name  *string `json:"name"`
		Emoji *string `json:"emoji"`
	}
	if err := e.BindBody(&request); err != nil || request.Name == nil && request.Emoji == nil {
		return apis.NewBadRequestError("Choose a list name or emoji.", nil)
	}
	if request.Name != nil && utf8.RuneCountInString(*request.Name) > 120 {
		return apis.NewBadRequestError("List name too long.", nil)
	}
	if request.Emoji != nil && (strings.TrimSpace(*request.Emoji) == "" || utf8.RuneCountInString(*request.Emoji) > 32 || strings.IndexFunc(*request.Emoji, unicode.IsControl) >= 0) {
		return apis.NewBadRequestError("Invalid list emoji.", nil)
	}
	var list *core.Record
	err := e.App.RunInTransaction(func(tx core.App) error {
		if role := memberRole(tx, id, e.Auth.Id); role != "owner" && role != "editor" {
			return apis.NewForbiddenError("List administrator required.", nil)
		}
		record, err := tx.FindRecordById("shopping_lists", id)
		if err != nil {
			return err
		}
		list = record
		// Preserve JSON numbers and old keys without converting them to floats.
		var data map[string]json.RawMessage
		if list.GetString("data") != "" {
			if err := list.UnmarshalJSONField("data", &data); err != nil {
				return err
			}
		}
		if data == nil {
			data = make(map[string]json.RawMessage)
		}
		if request.Name != nil {
			name := strings.TrimSpace(*request.Name)
			if name == "" {
				list.Set("name", "Shopping list")
				data["listName"] = json.RawMessage("null")
			} else {
				list.Set("name", name)
				data["listName"], err = json.Marshal(name)
				if err != nil {
					return err
				}
			}
		}
		if request.Emoji != nil {
			data["emoji"], err = json.Marshal(strings.TrimSpace(*request.Emoji))
			if err != nil {
				return err
			}
		}
		list.Set("data", data)
		return tx.Save(list)
	})
	if err != nil {
		return err
	}
	return e.JSON(http.StatusOK, map[string]any{"id": id, "name": list.GetString("name"), "data": list.Get("data"), "updated": list.GetString("updated")})
}

// Keep invitation tokens, membership details and private list data out of
// the public response. Older versions only updated the name inside data.
func publicListDetails(list *core.Record) map[string]string {
	out := map[string]string{"name": list.GetString("name")}
	var data map[string]any
	if err := list.UnmarshalJSONField("data", &data); err == nil {
		if value, ok := data["listName"]; ok {
			if name, ok := value.(string); ok {
				out["name"] = name
			} else if value == nil {
				out["name"] = ""
			}
		}
		if emoji, ok := data["emoji"].(string); ok {
			out["emoji"] = emoji
		}
	}
	return out
}
