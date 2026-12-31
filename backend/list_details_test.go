package main

import (
	"encoding/json"
	"strings"
	"testing"
)

func TestListDetailsMergeAcrossClientsAndReachPublicView(t *testing.T) {
	app := regressionApp(t)
	registerRoutes(app, t.TempDir())
	owner, list := regressionList(t, app)
	link := newShareToken()
	list.Set("share_token", link)
	list.Set("share_mode", "read")
	list.Set("data", map[string]any{"extra": "private", "listName": "Original", "emoji": "🏡"})
	if err := app.Save(list); err != nil {
		t.Fatal(err)
	}
	admin, guest := removalUser(t, app), removalUser(t, app)
	if err := joinAsAdmin(app, list.Id, admin.Id); err != nil {
		t.Fatal(err)
	}
	saveRegressionRecord(t, app, "list_guests", map[string]any{"list": list.Id, "user": guest.Id})
	handler := regressionRouter(t, app)
	ownerToken, _ := owner.NewAuthToken()
	adminToken, _ := admin.NewAuthToken()
	guestToken, _ := guest.NewAuthToken()
	for _, tc := range []struct {
		token, body string
		code        int
	}{
		{ownerToken, `{"name":"  Casa nova  "}`, 200},
		{adminToken, `{"emoji":"🏖️"}`, 200},
		{guestToken, `{"emoji":"🥕"}`, 403},
		{ownerToken, `{"emoji":" "}`, 400},
		{ownerToken, `{"owner":"newowner"}`, 400},
	} {
		res := regressionRequest(handler, "PATCH", "/api/shoplist/lists/"+list.Id+"/details", tc.token, tc.body)
		if res.Code != tc.code {
			t.Fatalf("expected %d, received %d %s", tc.code, res.Code, res.Body.String())
		}
	}
	get := regressionRequest(handler, "GET", "/api/shoplist/lists/"+list.Id+"/sync", adminToken, "")
	var sync struct {
		List struct {
			Name string
			Data map[string]string
		}
	}
	if err := json.Unmarshal(get.Body.Bytes(), &sync); err != nil || sync.List.Name != "Casa nova" || sync.List.Data["emoji"] != "🏖️" || sync.List.Data["extra"] != "private" || sync.List.Data["listName"] != "Casa nova" {
		t.Fatal("details lost", err)
	}
	snapshot := regressionRequest(handler, "GET", "/api/shoplist/public/"+link, "", "")
	var public struct{ List map[string]string }
	if err := json.Unmarshal(snapshot.Body.Bytes(), &public); err != nil || public.List["name"] != "Casa nova" || public.List["emoji"] != "🏖️" || len(public.List) != 2 || strings.Contains(snapshot.Body.String(), "private") {
		t.Fatal("wrong public list summary")
	}
	if dir := directoryFor(t, handler, admin); dir.Lists[0].Emoji != "🏖️" || dir.Lists[0].Name != "Casa nova" {
		t.Fatalf("incorrect recovered details: %+v", dir)
	}
}

func TestGuestCanRemoveOnlyTheirLinkAndRejoin(t *testing.T) {
	app := regressionApp(t)
	registerRoutes(app, t.TempDir())
	owner, list := regressionList(t, app)
	user := removalUser(t, app)
	link := newShareToken()
	list.Set("share_token", link)
	list.Set("share_mode", "shop")
	if err := app.Save(list); err != nil {
		t.Fatal(err)
	}
	token, _ := user.NewAuthToken()
	handler := regressionRouter(t, app)
	join := func() {
		resp := regressionRequest(handler, "POST", "/api/shoplist/join/"+link, token, "")
		if resp.Code != 200 {
			t.Fatal(resp.Body.String())
		}
	}
	join()
	before := directoryFor(t, handler, user)
	payload := `{"scope":"me","membershipId":"` + before.Lists[0].MembershipID + `"}`
	resp := regressionRequest(handler, "POST", "/api/shoplist/lists/"+list.Id+"/remove", token, payload)
	if resp.Code != 200 {
		t.Fatal(resp.Body.String())
	}
	if dir := directoryFor(t, handler, user); len(dir.Lists) != 0 || len(dir.Removed) != 1 {
		t.Fatal("guest not removed")
	}
	if memberRole(app, list.Id, owner.Id) != "owner" {
		t.Fatal("owner removed")
	}
	join()
	if dir := directoryFor(t, handler, user); len(dir.Lists) != 1 || dir.Lists[0].Role != "guest" || len(dir.Removed) != 0 {
		t.Fatal("link did not restore guest")
	}
}
