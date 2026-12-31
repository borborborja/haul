package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"slices"
	"strings"
	"testing"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
)

func directoryFor(t *testing.T, handler http.Handler, user *core.Record) listDirectory {
	t.Helper()
	token, err := user.NewAuthToken()
	if err != nil {
		t.Fatal(err)
	}
	response := regressionRequest(handler, "GET", "/api/shoplist/lists/mine", token, "")
	var dir listDirectory
	if response.Code != 200 || json.Unmarshal(response.Body.Bytes(), &dir) != nil || dir.UserID != user.Id || dir.Lists == nil || dir.Removed == nil {
		t.Fatalf("invalid directory %d %s", response.Code, response.Body.String())
	}
	if strings.Contains(response.Body.String(), "invite_code") || response.Header().Get("Cache-Control") != "private, no-store" {
		t.Fatal("private directory leaked a secret or is cacheable")
	}
	return dir
}

func removalUser(t *testing.T, app core.App) *core.Record {
	t.Helper()
	return saveRegressionRecord(t, app, "users", map[string]any{
		"email": newShareToken() + "@test.invalid", "password": "secret123456", "account_type": "account",
	})
}

func TestLeaveListPreservesOtherMembersAndAllowsExplicitRejoin(t *testing.T) {
	app := regressionApp(t)
	registerRoutes(app, t.TempDir())
	owner, list := regressionList(t, app)
	list.Set("data", map[string]any{"listName": "Casa", "emoji": "🏖️", "other": "unrelated"})
	if err := app.Save(list); err != nil {
		t.Fatal(err)
	}
	editor := removalUser(t, app)
	handler := regressionRouter(t, app)
	token, _ := editor.NewAuthToken()
	join := func() {
		t.Helper()
		resp := regressionRequest(handler, "POST", "/api/shoplist/lists/join", token, fmt.Sprintf(`{"code":%q}`, list.GetString("invite_code")))
		if resp.Code != 200 {
			t.Fatal(resp.Body.String())
		}
	}
	join()
	before := directoryFor(t, handler, editor)
	if len(before.Lists) != 1 || before.Lists[0].Role != "admin" || before.Lists[0].Name != "Casa" || before.Lists[0].Emoji != "🏖️" {
		t.Fatalf("%+v", before)
	}
	path := "/api/shoplist/lists/" + list.Id + "/remove"
	me := fmt.Sprintf(`{"scope":"me","membershipId":%q}`, before.Lists[0].MembershipID)
	if res := regressionRequest(handler, "POST", path, token, me); res.Code != 200 {
		t.Fatalf("%d: %s", res.Code, res.Body.String())
	}
	removed := directoryFor(t, handler, editor)
	if !slices.Equal(removed.Removed, []string{list.Id}) || len(removed.Lists) != 0 {
		t.Fatalf("still restored: %+v", removed)
	}
	if res := regressionRequest(handler, "GET", "/api/shoplist/lists/"+list.Id+"/sync", token, ""); res.Code != 403 {
		t.Fatalf("retained list access: %d", res.Code)
	}
	restore := regressionRequest(handler, "POST", "/api/shoplist/lists/join", token,
		fmt.Sprintf(`{"code":%q,"restore":true}`, list.GetString("invite_code")))
	var receipt struct {
		Removed bool   `json:"removed"`
		UserID  string `json:"userId"`
		ID      string `json:"id"`
	}
	if restore.Code != 200 || json.Unmarshal(restore.Body.Bytes(), &receipt) != nil || !receipt.Removed ||
		receipt.UserID != editor.Id || receipt.ID != list.Id || len(directoryFor(t, handler, editor).Lists) != 0 {
		t.Fatalf("legacy reconnect reverted a removal: %s", restore.Body.String())
	}
	other := directoryFor(t, handler, owner)
	if len(other.Lists) != 1 || other.Lists[0].Role != "owner" || len(other.Removed) != 0 {
		t.Fatalf("affected owner %+v", other)
	}
	join()
	rejoined := directoryFor(t, handler, editor)
	if len(rejoined.Lists) != 1 || len(rejoined.Removed) != 0 || rejoined.Lists[0].MembershipID == before.Lists[0].MembershipID {
		t.Fatalf("could not rejoin: %+v", rejoined)
	}
	if res := regressionRequest(handler, "POST", path, token, strings.Replace(me, `"me"`, `"everyone"`, 1)); res.Code != 409 {
		t.Fatalf("stale confirmation: %d", res.Code)
	}
	if memberRole(app, list.Id, editor.Id) != "editor" {
		t.Fatal("stale action deleted membership")
	}
}

func TestOwnerLeavingTransfersOnlyToAnAdministrator(t *testing.T) {
	for _, otherAdmin := range []bool{false, true} {
		t.Run(fmt.Sprint(otherAdmin), func(t *testing.T) {
			app := regressionApp(t)
			registerRoutes(app, t.TempDir())
			owner, list := regressionList(t, app)
			admin, guest := removalUser(t, app), removalUser(t, app)
			adminLink, link := newShareToken(), newShareToken()
			list.Set("admin_token", adminLink)
			list.Set("share_token", link)
			list.Set("share_mode", "read")
			if err := app.Save(list); err != nil {
				t.Fatal(err)
			}
			saveRegressionRecord(t, app, "list_guests", map[string]any{"list": list.Id, "user": guest.Id})
			if otherAdmin {
				if err := joinAsAdmin(app, list.Id, admin.Id); err != nil {
					t.Fatal(err)
				}
			}
			handler := regressionRouter(t, app)
			token, _ := owner.NewAuthToken()
			base := "/api/shoplist/lists/" + list.Id
			me := directoryFor(t, handler, owner).Lists[0]
			if res := regressionRequest(handler, "POST", base+"/remove", token, fmt.Sprintf(`{"scope":"me","membershipId":%q}`, me.MembershipID)); res.Code != 200 {
				t.Fatal(res.Body.String())
			}
			if dir := directoryFor(t, handler, owner); len(dir.Lists) != 0 || len(dir.Removed) != 1 {
				t.Fatalf("owner retained: %+v", dir)
			}
			if res := regressionRequest(handler, "GET", base+"/share", token, ""); res.Code != 403 {
				t.Fatal("previous owner may still manage public links")
			}
			if res := regressionRequest(handler, "GET", "/api/shoplist/public/"+link, "", ""); res.Code != 200 {
				t.Fatal("link revoked by personal leave")
			}
			if guestDir := directoryFor(t, handler, guest); len(guestDir.Lists) != 1 || guestDir.Lists[0].Role != "guest" || guestDir.Lists[0].Name != "" {
				t.Fatal("guest was promoted or exposed metadata")
			}
			if !otherAdmin {
				stored, err := app.FindRecordById("shopping_lists", list.Id)
				if err != nil || stored.GetString("owner") != "" {
					t.Fatal("without an admin, leave links usable and no owner")
				}
				adminToken, _ := admin.NewAuthToken()
				if res := regressionRequest(handler, "POST", "/api/shoplist/join/"+adminLink, adminToken, ""); res.Code != 200 {
					t.Fatal(res.Body.String())
				}
			}
			if dir := directoryFor(t, handler, admin); len(dir.Lists) != 1 || dir.Lists[0].Role != "owner" || memberRole(app, list.Id, admin.Id) != "owner" {
				t.Fatal("missing successor")
			}
		})
	}
}

func TestRemoveEverywhereRequiresCurrentAdminAndRevokesLinks(t *testing.T) {
	for _, actor := range []string{"owner", "admin"} {
		t.Run(actor, func(t *testing.T) {
			app := regressionApp(t)
			registerRoutes(app, t.TempDir())
			registerLastEditor(app)
			owner, list := regressionList(t, app)
			editor, guest := removalUser(t, app), removalUser(t, app)
			stranger, other := regressionList(t, app)
			if err := joinAsAdmin(app, list.Id, editor.Id); err != nil {
				t.Fatal(err)
			}
			link := newShareToken()
			list.Set("share_token", link)
			list.Set("share_mode", "plan")
			if err := app.Save(list); err != nil {
				t.Fatal(err)
			}
			saveRegressionRecord(t, app, "list_guests", map[string]any{"list": list.Id, "user": guest.Id})
			saveRegressionRecord(t, app, "shopping_items", map[string]any{"list": list.Id, "name": "Pomes", "in_list": true})
			saveRegressionRecord(t, app, "list_invites", map[string]any{"list": list.Id, "user": stranger.Id, "inviter": owner.Id, "role": "editor"})
			handler := regressionRouter(t, app)
			user := owner
			if actor == "admin" {
				user = editor
			}
			token, _ := user.NewAuthToken()
			guestToken, _ := guest.NewAuthToken()
			strangerToken, _ := stranger.NewAuthToken()
			dir := directoryFor(t, handler, user)
			payload := fmt.Sprintf(`{"scope":"everyone","membershipId":%q}`, dir.Lists[0].MembershipID)
			path := "/api/shoplist/lists/" + list.Id + "/remove"
			for _, tc := range []struct {
				auth, body string
				code       int
			}{
				{"", payload, 401},
				{token, "{}", 400},
				{token, strings.Replace(payload, "everyone", "all", 1), 400},
				{strangerToken, payload, 403},
				{guestToken, fmt.Sprintf(`{"scope":"everyone","membershipId":%q}`, directoryFor(t, handler, guest).Lists[0].MembershipID), 403},
				{token, payload, 200},
			} {
				res := regressionRequest(handler, "POST", path, tc.auth, tc.body)
				if res.Code != tc.code {
					t.Fatalf("expected %d, received %d: %s", tc.code, res.Code, res.Body.String())
				}
			}
			for _, u := range []*core.Record{owner, editor, guest} {
				result := directoryFor(t, handler, u)
				if !slices.Equal(result.Removed, []string{list.Id}) || len(result.Lists) > 0 {
					t.Fatalf("not removed %+v", result)
				}
			}
			if res := regressionRequest(handler, "GET", "/api/shoplist/public/"+link, "", ""); res.Code != 404 {
				t.Fatalf("public link still accessible: %d", res.Code)
			}
			if d := directoryFor(t, handler, stranger); len(d.Lists) != 1 || d.Lists[0].ID != other.Id || len(d.Removed) != 0 {
				t.Fatal("affected unrelated list")
			}
			for _, table := range []string{"list_members", "list_guests", "list_invites", "shopping_items", "list_history"} {
				n, err := app.CountRecords(table, dbx.HashExp{"list": list.Id})
				if err != nil || n != 0 {
					t.Fatalf("cascade %s: %d %v", table, n, err)
				}
			}
			var count int
			if err := app.DB().NewQuery("SELECT count(*) FROM _haul_changes WHERE list_id = {:id}").Bind(dbx.Params{"id": list.Id}).Row(&count); err != nil || count != 0 {
				t.Fatal("delta tombstones still present")
			}
		})
	}
}

func TestRemovalTransactionNeverLeavesAPartialTransferOrMarker(t *testing.T) {
	for _, scope := range []string{"me", "everyone"} {
		t.Run(scope, func(t *testing.T) {
			app := regressionApp(t)
			registerRoutes(app, t.TempDir())
			owner, list := regressionList(t, app)
			admin := removalUser(t, app)
			if err := joinAsAdmin(app, list.Id, admin.Id); err != nil {
				t.Fatal(err)
			}
			handler := regressionRouter(t, app)
			before := directoryFor(t, handler, owner)
			token, _ := owner.NewAuthToken()
			// Fail the last write, after transferring ownership or after
			// writing the markers for the other members of the list.
			event := "BEFORE INSERT ON _haul_list_removals"
			if scope == "everyone" {
				event = "BEFORE DELETE ON shopping_lists"
			}
			if _, err := app.DB().NewQuery("CREATE TRIGGER fail_removal " + event + " BEGIN SELECT RAISE(ABORT, 'storage failure'); END").Execute(); err != nil {
				t.Fatal(err)
			}
			res := regressionRequest(handler, "POST", "/api/shoplist/lists/"+list.Id+"/remove", token,
				fmt.Sprintf(`{"scope":%q,"membershipId":%q}`, scope, before.Lists[0].MembershipID))
			if res.Code < 400 {
				t.Fatal("failed write acknowledged")
			}
			for _, person := range []*core.Record{owner, admin} {
				dir := directoryFor(t, handler, person)
				if len(dir.Removed) != 0 || len(dir.Lists) != 1 || dir.Lists[0].ID != list.Id ||
					(dir.Lists[0].Role == "owner") != (person.Id == owner.Id) {
					t.Fatalf("inconsistent after rollback: %+v", dir)
				}
			}
			if memberRole(app, list.Id, owner.Id) != "owner" || memberRole(app, list.Id, admin.Id) != "editor" {
				t.Fatal("membership roles changed after failed removal")
			}
		})
	}
}

func TestGuestCanLeaveWithoutRevokingTheLinkAndRejoinExplicitly(t *testing.T) {
	app := regressionApp(t)
	registerRoutes(app, t.TempDir())
	owner, list := regressionList(t, app)
	link := newShareToken()
	list.Set("share_token", link)
	list.Set("share_mode", "plan")
	if err := app.Save(list); err != nil {
		t.Fatal(err)
	}
	viewer := removalUser(t, app)
	token, _ := viewer.NewAuthToken()
	handler := regressionRouter(t, app)
	health := regressionRequest(handler, "GET", "/api/shoplist/health", "", "")
	if !strings.Contains(health.Body.String(), `"supports_list_removal":true`) || !strings.Contains(health.Body.String(), `"supports_list_details":true`) {
		t.Fatal(health.Body.String())
	}
	join := func() directoryEntry {
		t.Helper()
		if res := regressionRequest(handler, "POST", "/api/shoplist/join/"+link, token, ""); res.Code != 200 {
			t.Fatal(res.Body.String())
		}
		dir := directoryFor(t, handler, viewer)
		if len(dir.Lists) != 1 || dir.Lists[0].Role != "guest" || dir.Lists[0].Name != "" || dir.Lists[0].Emoji != "" || len(dir.Removed) != 0 {
			t.Fatalf("unexpected guest directory %+v", dir)
		}
		return dir.Lists[0]
	}
	guest := join()
	invite := saveRegressionRecord(t, app, "list_invites", map[string]any{"list": list.Id, "user": viewer.Id, "inviter": owner.Id, "role": "editor"})
	response := regressionRequest(handler, "POST", "/api/shoplist/lists/"+list.Id+"/remove", token,
		fmt.Sprintf(`{"scope":"me","membershipId":%q}`, guest.MembershipID))
	if response.Code != 200 {
		t.Fatal(response.Body.String())
	}
	if dir := directoryFor(t, handler, viewer); len(dir.Lists) != 0 || !slices.Equal(dir.Removed, []string{list.Id}) {
		t.Fatalf("guest can still recover the list: %+v", dir)
	}
	if n, err := app.CountRecords("list_invites", dbx.HashExp{"list": list.Id, "user": viewer.Id}); err != nil || n != 0 {
		t.Fatalf("pending invitation survived: %d %v", n, err)
	}
	if res := regressionRequest(handler, "POST", "/api/shoplist/invites/"+invite.Id+"/accept", token, ""); res.Code != 404 {
		t.Fatalf("previous invitation restored a removed list: %d", res.Code)
	}
	if join().MembershipID == guest.MembershipID || memberRole(app, list.Id, owner.Id) != "owner" {
		t.Fatal("guest rejoin reused old membership or changed ownership")
	}
}

func TestOwnerTransferPrefersARegisteredAdministrator(t *testing.T) {
	app := regressionApp(t)
	registerRoutes(app, t.TempDir())
	owner, list := regressionList(t, app)
	device := saveRegressionRecord(t, app, "users", map[string]any{
		"email": newShareToken() + "@test.invalid", "password": "device12345", "account_type": "guest",
	})
	registered := removalUser(t, app)
	for _, u := range []*core.Record{device, registered} {
		if err := joinAsAdmin(app, list.Id, u.Id); err != nil {
			t.Fatal(err)
		}
	}
	handler := regressionRouter(t, app)
	token, _ := owner.NewAuthToken()
	membership := directoryFor(t, handler, owner).Lists[0]
	response := regressionRequest(handler, "POST", "/api/shoplist/lists/"+list.Id+"/remove", token,
		fmt.Sprintf(`{"scope":"me","membershipId":%q}`, membership.MembershipID))
	if response.Code != 200 || memberRole(app, list.Id, registered.Id) != "owner" || memberRole(app, list.Id, device.Id) != "editor" {
		t.Fatalf("wrong successor: %d %s", response.Code, response.Body.String())
	}
}
