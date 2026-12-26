package main

import (
	"encoding/json"
	"errors"
	"net/http"
	"testing"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
)

type changeResponse struct {
	Cursor  string                      `json:"cursor"`
	Full    bool                        `json:"full"`
	List    map[string]any              `json:"list"`
	Items   []map[string]any            `json:"items"`
	Deleted []string                    `json:"deleted"`
	Catalog map[string][]map[string]any `json:"catalog"`
}

func TestListSync(t *testing.T) {
	app := regressionApp(t)
	registerRoutes(app, t.TempDir())
	registerLastEditor(app)
	owner, list := regressionList(t, app)
	other, otherList := regressionList(t, app)
	token, err := owner.NewAuthToken()
	if err != nil {
		t.Fatal(err)
	}
	otherToken, err := other.NewAuthToken()
	if err != nil {
		t.Fatal(err)
	}
	handler := regressionRouter(t, app)
	get := func(id, auth, since string, code int) changeResponse {
		t.Helper()
		res := regressionRequest(handler, http.MethodGet, "/api/shoplist/lists/"+id+"/sync?since="+since, auth, "")
		if res.Code != code {
			t.Fatalf("expected %d, received %d: %s", code, res.Code, res.Body.String())
		}
		var out changeResponse
		if code == http.StatusOK {
			if err := json.Unmarshal(res.Body.Bytes(), &out); err != nil {
				t.Fatal(err)
			}
			if len(out.Cursor) != 32 || out.Items == nil || out.Deleted == nil || res.Header().Get("Cache-Control") != "private, no-store" {
				t.Fatalf("invalid sync response: %s", res.Body.String())
			}
		}
		return out
	}
	get(list.Id, "", "", http.StatusUnauthorized)
	get(list.Id, otherToken, "", http.StatusForbidden)
	initial := get(list.Id, token, "", 200)
	if !initial.Full || len(initial.Catalog) != 4 || initial.List["invite_code"] != list.GetString("invite_code") {
		t.Fatal(initial)
	}
	member := saveRegressionRecord(t, app, "list_members", map[string]any{"list": list.Id, "user": other.Id, "role": "editor"})
	foreign := get(otherList.Id, otherToken, "", 200)
	editor := get(list.Id, otherToken, foreign.Cursor, 200)
	if !editor.Full || editor.List["invite_code"] != nil || editor.List["share_token"] != nil || editor.List["last_editor"] != nil {
		t.Fatal(editor)
	}
	if err := app.Delete(member); err != nil {
		t.Fatal(err)
	}
	get(list.Id, otherToken, editor.Cursor, http.StatusForbidden)

	a := saveRegressionRecord(t, app, "shopping_items", map[string]any{"list": list.Id, "name": "Milk", "in_list": true})
	b := saveRegressionRecord(t, app, "shopping_items", map[string]any{"list": list.Id, "name": "Bread", "in_list": true})
	saveRegressionRecord(t, app, "shopping_items", map[string]any{"list": otherList.Id, "name": "Other"})
	added := get(list.Id, token, initial.Cursor, 200)
	if added.Full || added.Catalog != nil || len(added.Items) != 2 || len(added.Deleted) != 0 {
		t.Fatal(added)
	}
	if res := regressionRequest(handler, http.MethodPatch, "/api/collections/shopping_items/records/"+a.Id, token, `{"quantity":"2 L"}`); res.Code != 200 {
		t.Fatal(res.Body.String())
	}
	if res := regressionRequest(handler, http.MethodPatch, "/api/collections/shopping_items/records/"+a.Id, token, `{"checked":true}`); res.Code != 200 {
		t.Fatal(res.Body.String())
	}
	if err := app.Delete(b); err != nil {
		t.Fatal(err)
	}
	delta := get(list.Id, token, added.Cursor, 200)
	if delta.Full || delta.Catalog != nil || len(delta.Items) != 1 || delta.Items[0]["id"] != a.Id || delta.Items[0]["checked"] != true || delta.Items[0]["quantity"] != "2 L" || len(delta.Deleted) != 1 || delta.Deleted[0] != b.Id {
		t.Fatal(delta)
	}
	if err := app.RunInTransaction(func(tx core.App) error {
		if err := tx.Delete(a); err != nil {
			t.Fatal(err)
		}
		return errors.New("simulate rollback")
	}); err == nil {
		t.Fatal("transaction should have rolled back")
	}
	same := get(list.Id, token, delta.Cursor, 200)
	if same.Cursor != delta.Cursor || same.Full || same.Catalog != nil || len(same.Items)+len(same.Deleted) != 0 {
		t.Fatal(same)
	}
	cat := saveRegressionRecord(t, app, "list_categories", map[string]any{"list": list.Id, "key": "fresh", "name": "Fresh"})
	saveRegressionRecord(t, app, "list_items", map[string]any{"list": list.Id, "category_key": "fresh", "name": "Peaches"})
	catalog := get(list.Id, token, same.Cursor, 200)
	if catalog.Full || len(catalog.Items) != 0 || len(catalog.Catalog["list_items"]) != 1 || len(catalog.Catalog["list_categories"]) != 1 {
		t.Fatal(catalog)
	}
	if err := app.Delete(cat); err != nil {
		t.Fatal(err)
	}
	if c := get(list.Id, token, catalog.Cursor, 200).Catalog; len(c) != 4 || len(c["list_categories"]) != 0 {
		t.Fatal(c)
	}

	// Fall back to the full truth when a slow client leaves the retained window.
	if _, err := app.DB().NewQuery(`WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<300)
        INSERT INTO _haul_changes(list_id,item_id) SELECT {:list}, {:item} FROM n`).Bind(dbx.Params{"list": list.Id, "item": a.Id}).Execute(); err != nil {
		t.Fatal(err)
	}
	stale := get(list.Id, token, added.Cursor, 200)
	if !stale.Full || len(stale.Items) != 1 || stale.Catalog == nil {
		t.Fatal(stale)
	}
	count := func() int {
		var count int
		if err := app.DB().NewQuery("SELECT count(*) FROM _haul_changes WHERE list_id = {:id}").Bind(dbx.Params{"id": list.Id}).Row(&count); err != nil {
			t.Fatal(err)
		}
		return count
	}
	if count() != 256 {
		t.Fatal("list log is not bounded")
	}
	if err := app.Delete(list); err != nil {
		t.Fatal(err)
	}
	if count() != 0 {
		t.Fatal("orphaned list log")
	}
}

func TestListPresence(t *testing.T) {
	app := regressionApp(t)
	registerRoutes(app, t.TempDir())
	owner, list := regressionList(t, app)
	other, _ := regressionList(t, app)
	token, _ := owner.NewAuthToken()
	secondToken, _ := other.NewAuthToken()
	handler := regressionRouter(t, app)
	request := func(method string, auth string, status int, count int) {
		t.Helper()
		res := regressionRequest(handler, method, "/api/shoplist/lists/"+list.Id+"/presence", auth, "")
		if res.Code != status {
			t.Fatalf("presence returned %d %s", res.Code, res.Body.String())
		}
		if status != 200 {
			return
		}
		var users []map[string]any
		if err := json.Unmarshal(res.Body.Bytes(), &users); err != nil || len(users) != count {
			t.Fatal(res.Body.String())
		}
		for _, u := range users {
			if u["email"] != nil || u["current_list"] != nil || u["lastActiveAt"] == "" {
				t.Fatal(u)
			}
		}
	}
	request("POST", secondToken, 403, 0)
	request("GET", token, 200, 0)
	request("POST", token, 200, 1)
	member := saveRegressionRecord(t, app, "list_members", map[string]any{"list": list.Id, "user": other.Id, "role": "editor"})
	request("POST", secondToken, 200, 2)
	if err := app.Delete(member); err != nil {
		t.Fatal(err)
	}
	request("GET", token, 200, 1)
}

func TestListBatchLimitsAreScopedAndRespectOverrides(t *testing.T) {
	limits := core.RateLimitsConfig{Rules: []core.RateLimitRule{
		{Label: "*:create", MaxRequests: 20, Duration: 5},
		{Label: "list_items:create", MaxRequests: 6, Duration: 30},
	}}
	configureListBatches(&limits)
	configureListBatches(&limits)
	if len(limits.Rules) != 3 {
		t.Fatalf("unexpected limits: %+v", limits.Rules)
	}
	for _, tc := range []struct {
		collection, audience string
		want                 int
	}{
		{"shopping_items", core.RateLimitRuleAudienceAuth, 120},
		{"list_items", core.RateLimitRuleAudienceAuth, 6},
		{"shopping_items", core.RateLimitRuleAudienceGuest, 20},
		{"users", core.RateLimitRuleAudienceAuth, 20},
	} {
		got, ok := limits.FindRateLimitRule([]string{tc.collection + ":create", "*:create"}, tc.audience, core.RateLimitRuleAudienceAll)
		if !ok || got.MaxRequests != tc.want {
			t.Errorf("%s %q: %+v", tc.collection, tc.audience, got)
		}
	}
	limits = core.RateLimitsConfig{Rules: []core.RateLimitRule{{Label: "*:create", MaxRequests: 10, Duration: 10}}}
	configureListBatches(&limits)
	if len(limits.Rules) != 1 {
		t.Fatal("overrode a custom limit")
	}
}
