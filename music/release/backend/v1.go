package main

import (
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/idzamshah79-gif/mrx/backend/config"
	"github.com/idzamshah79-gif/mrx/backend/streak"
)

const officialReleasesPage = "https://github.com/idzamshah79-gif/mrx/releases"

var (
	streakStore   = streak.NewStore(config.StreakThresholdSec, config.StreakDailyGoalSec, config.StreakDataPath)
	streakLimiter = newIPRateLimiter(time.Minute, 60, config.RateLimitMaxEntries)
)

type appReleaseInfo struct {
	PackageID               string `json:"packageId"`
	LatestVersionName       string `json:"latestVersionName"`
	LatestVersionCode       int    `json:"latestVersionCode"`
	MinSupportedVersionCode int    `json:"minSupportedVersionCode"`
	ReleaseNotes            string `json:"releaseNotes"`
	ApkDownloadURL          string `json:"apkDownloadUrl"`
	ApkFileSize             int64  `json:"apkFileSize"`
	ApkSha256               string `json:"apkSha256"`
	ReleaseChannel          string `json:"releaseChannel"`
	RequiredUpdate          bool   `json:"requiredUpdate"`
	ReleasesURL             string `json:"releasesUrl"`
}

func currentReleaseInfo() appReleaseInfo {
	apkURL := sanitizeOfficialReleaseURL(config.AppApkURL)
	return appReleaseInfo{
		PackageID:               config.AppPackageID,
		LatestVersionName:       config.AppVersionName,
		LatestVersionCode:       config.AppVersionCode,
		MinSupportedVersionCode: config.AppMinVersionCode,
		ReleaseNotes:            config.AppReleaseNotes,
		ApkDownloadURL:          apkURL,
		ApkFileSize:             config.AppApkSize,
		ApkSha256:               config.AppApkSha256,
		ReleaseChannel:          config.AppChannel,
		RequiredUpdate:          config.AppRequired,
		ReleasesURL:             officialReleasesPage,
	}
}

// sanitizeOfficialReleaseURL allows only official GitHub release asset URLs for this repo.
func sanitizeOfficialReleaseURL(raw string) string {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return ""
	}
	parsed, err := url.Parse(trimmed)
	if err != nil || parsed.Scheme != "https" || !strings.EqualFold(parsed.Host, "github.com") {
		return ""
	}
	if !strings.HasPrefix(parsed.Path, "/idzamshah79-gif/mrx/releases/") {
		return ""
	}
	return parsed.String()
}

func parseTZOffset(r *http.Request) int {
	raw := strings.TrimSpace(r.URL.Query().Get("tzOffsetMinutes"))
	if raw == "" {
		return 0
	}
	val, err := strconv.Atoi(raw)
	if err != nil {
		return 0
	}
	return val
}

func handleStreakSummary(w http.ResponseWriter, r *http.Request) {
	clientID := r.URL.Query().Get("clientId")
	summary, err := streakStore.GetSummary(clientID, parseTZOffset(r))
	if err != nil {
		jsonError(w, http.StatusUnprocessableEntity, "invalid_client_id", err.Error())
		return
	}
	jsonResponse(w, http.StatusOK, summary)
}

func handleStreakHistory(w http.ResponseWriter, r *http.Request) {
	clientID := r.URL.Query().Get("clientId")
	month := r.URL.Query().Get("month")
	history, err := streakStore.GetHistory(clientID, month, parseTZOffset(r))
	if err != nil {
		jsonError(w, http.StatusUnprocessableEntity, "invalid_streak_query", err.Error())
		return
	}
	jsonResponse(w, http.StatusOK, history)
}

func handleStreakCheckIn(w http.ResponseWriter, r *http.Request) {
	if !streakLimiter.Allow(clientIP(r)) {
		jsonError(w, http.StatusTooManyRequests, "rate_limited", "Too many streak check-ins from this address.")
		return
	}
	var req streak.CheckInRequest
	if !decodeJSONBody(w, r, &req) {
		return
	}
	result, err := streakStore.CheckIn(req)
	if err != nil {
		jsonError(w, http.StatusUnprocessableEntity, "invalid_checkin", err.Error())
		return
	}
	jsonResponse(w, http.StatusOK, result)
}

func handleStreakLeaderboard(w http.ResponseWriter, r *http.Request) {
	limit := 10
	if raw := strings.TrimSpace(r.URL.Query().Get("limit")); raw != "" {
		if parsed, err := strconv.Atoi(raw); err == nil {
			limit = parsed
		}
	}
	entries := streakStore.Leaderboard(limit, parseTZOffset(r))
	jsonResponse(w, http.StatusOK, map[string]interface{}{
		"entries": entries,
	})
}

func handleAppVersion(w http.ResponseWriter, _ *http.Request) {
	jsonResponse(w, http.StatusOK, currentReleaseInfo())
}

func handleAppReleases(w http.ResponseWriter, _ *http.Request) {
	rel := currentReleaseInfo()
	jsonResponse(w, http.StatusOK, map[string]interface{}{
		"packageId": rel.PackageID,
		"releases":  []appReleaseInfo{rel},
	})
}

func handleAppDownload(w http.ResponseWriter, r *http.Request) {
	rel := currentReleaseInfo()
	target := rel.ApkDownloadURL
	if target == "" {
		target = rel.ReleasesURL
	}
	http.Redirect(w, r, target, http.StatusFound)
}
