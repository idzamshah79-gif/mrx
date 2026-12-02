package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/idzamshah79-gif/mrx/backend/streak"
)

func setupV1TestServer() *httptest.Server {
	streakStore = streak.NewStore(60, 900, "")
	return httptest.NewServer(corsMiddleware(buildMux()))
}

func TestV1StreakAndUpdateEndpoints(t *testing.T) {
	ts := setupV1TestServer()
	defer ts.Close()

	// 1. Check-in creates a qualifying day and computes streak server-side
	body, _ := json.Marshal(streak.CheckInRequest{
		ClientID:        "client-v1-test",
		SessionID:       "session-001",
		TrackID:         "dQw4w9WgXcQ",
		ListenedSeconds: 90,
	})
	resp, err := http.Post(ts.URL+"/api/v1/streak/check-in", "application/json", bytes.NewReader(body))
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("POST /api/v1/streak/check-in failed: status=%v err=%v", resp, err)
	}
	var checkOut streak.CheckInResult
	if err := json.NewDecoder(resp.Body).Decode(&checkOut); err != nil {
		t.Fatalf("decode check-in: %v", err)
	}
	resp.Body.Close()
	if !checkOut.Accepted || checkOut.Summary.CurrentStreak != 1 || checkOut.Summary.TodayListeningSeconds != 90 {
		t.Fatalf("unexpected streak summary: %+v", checkOut)
	}

	// 2. Duplicate check-in is idempotent
	dupResp, err := http.Post(ts.URL+"/api/v1/streak/check-in", "application/json", bytes.NewReader(body))
	if err != nil || dupResp.StatusCode != http.StatusOK {
		t.Fatalf("duplicate check-in failed: %v", err)
	}
	var dupOut streak.CheckInResult
	_ = json.NewDecoder(dupResp.Body).Decode(&dupOut)
	dupResp.Body.Close()
	if !dupOut.Deduplicated || dupOut.Summary.TodayListeningSeconds != 90 {
		t.Fatalf("expected deduplication at 90s, got %+v", dupOut)
	}

	// 3. GET /api/v1/streak & history & leaderboard
	getResp, err := http.Get(ts.URL + "/api/v1/streak?clientId=client-v1-test")
	if err != nil || getResp.StatusCode != http.StatusOK {
		t.Fatalf("GET /api/v1/streak failed: %v", err)
	}
	getResp.Body.Close()

	histResp, err := http.Get(ts.URL + "/api/v1/streak/history?clientId=client-v1-test")
	if err != nil || histResp.StatusCode != http.StatusOK {
		t.Fatalf("GET /api/v1/streak/history failed: %v", err)
	}
	histResp.Body.Close()

	lbResp, err := http.Get(ts.URL + "/api/v1/streak/leaderboard")
	if err != nil || lbResp.StatusCode != http.StatusOK {
		t.Fatalf("GET /api/v1/streak/leaderboard failed: %v", err)
	}
	lbResp.Body.Close()

	// 4. GET /api/v1/app/version and releases return com.mrx.music contract
	verResp, err := http.Get(ts.URL + "/api/v1/app/version")
	if err != nil || verResp.StatusCode != http.StatusOK {
		t.Fatalf("GET /api/v1/app/version failed: %v", err)
	}
	var ver appReleaseInfo
	_ = json.NewDecoder(verResp.Body).Decode(&ver)
	verResp.Body.Close()
	if ver.PackageID != "com.mrx.music" || ver.LatestVersionCode < 43 {
		t.Fatalf("unexpected /api/v1/app/version payload: %+v", ver)
	}

	// 5. Reject unsafe redirect targets in sanitizeOfficialReleaseURL
	if got := sanitizeOfficialReleaseURL("https://evil.example.com/app.apk"); got != "" {
		t.Fatalf("expected untrusted URL to be rejected, got %q", got)
	}
	if got := sanitizeOfficialReleaseURL("https://github.com/idzamshah79-gif/mrx/releases/download/v1.10.1/app.apk"); got == "" {
		t.Fatalf("expected official repo release URL to pass")
	}
}
