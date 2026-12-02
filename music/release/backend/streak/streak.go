package streak

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"
)

const (
	MaxSessionSeconds = 24 * 60 * 60
	MaxSeenSessions   = 256
	MaxTrackedClients = 50000
)

var (
	ErrInvalidClient  = errors.New("clientId must be 3-64 alphanumeric/hyphen/underscore characters")
	ErrInvalidSession = errors.New("sessionId must be non-empty and at most 128 characters")
	ErrInvalidSeconds = errors.New("listenedSeconds must be between 1 and 86400")
	ErrInvalidDate    = errors.New("localDate must match YYYY-MM-DD within +/- 1 day of UTC")

	clientIDRe = regexp.MustCompile(`^[A-Za-z0-9._-]{3,64}$`)
	dateRe     = regexp.MustCompile(`^\d{4}-\d{2}-\d{2}$`)
)

type DayActivity struct {
	Date            string `json:"date"`
	ListenedSeconds int    `json:"listenedSeconds"`
	Qualified       bool   `json:"qualified"`
	CheckIns        int    `json:"checkIns"`
}

type CheckInRequest struct {
	ClientID          string `json:"clientId"`
	SessionID         string `json:"sessionId"`
	TrackID           string `json:"trackId,omitempty"`
	ListenedSeconds   int    `json:"listenedSeconds"`
	LocalDate         string `json:"localDate,omitempty"`
	TimezoneOffsetMin int    `json:"timezoneOffsetMinutes"`
}

type CheckInResult struct {
	Accepted      bool    `json:"accepted"`
	Deduplicated  bool    `json:"deduplicated"`
	Summary       Summary `json:"summary"`
}

type Summary struct {
	ClientID             string        `json:"clientId"`
	CurrentStreak        int           `json:"currentStreak"`
	LongestStreak        int           `json:"longestStreak"`
	TotalListeningDays   int           `json:"totalListeningDays"`
	TodayListeningSeconds int          `json:"todayListeningSeconds"`
	DailyGoalSeconds     int           `json:"dailyGoalSeconds"`
	ThresholdSeconds     int           `json:"thresholdSeconds"`
	QualifiedToday       bool          `json:"qualifiedToday"`
	TodayDate            string        `json:"todayDate"`
	WeekDays             []DayActivity `json:"weekDays"`
}

type HistoryResponse struct {
	ClientID           string        `json:"clientId"`
	Month              string        `json:"month"`
	CurrentStreak      int           `json:"currentStreak"`
	LongestStreak      int           `json:"longestStreak"`
	TotalListeningDays int           `json:"totalListeningDays"`
	ThresholdSeconds   int           `json:"thresholdSeconds"`
	Days               []DayActivity `json:"days"`
}

type LeaderboardEntry struct {
	Handle             string `json:"handle"`
	CurrentStreak      int    `json:"currentStreak"`
	LongestStreak      int    `json:"longestStreak"`
	TotalListeningDays int    `json:"totalListeningDays"`
}

type dayBucket struct {
	Seconds  int `json:"seconds"`
	CheckIns int `json:"checkIns"`
}

type clientRecord struct {
	Days         map[string]dayBucket `json:"days"`
	SeenOrder    []string             `json:"seenOrder"`
	SeenSet      map[string]bool      `json:"seenSet,omitempty"`
	LastActiveAt int64                `json:"lastActiveAt"`
}

type persistedState struct {
	Clients map[string]*clientRecord `json:"clients"`
}

type Store struct {
	mu               sync.RWMutex
	thresholdSeconds int
	dailyGoalSeconds int
	dataPath         string
	nowFn            func() time.Time
	clients          map[string]*clientRecord
}

func NewStore(thresholdSeconds, dailyGoalSeconds int, dataPath string) *Store {
	if thresholdSeconds <= 0 {
		thresholdSeconds = 60
	}
	if dailyGoalSeconds < thresholdSeconds {
		dailyGoalSeconds = thresholdSeconds
	}
	s := &Store{
		thresholdSeconds: thresholdSeconds,
		dailyGoalSeconds: dailyGoalSeconds,
		dataPath:         strings.TrimSpace(dataPath),
		nowFn:            time.Now,
		clients:          make(map[string]*clientRecord),
	}
	s.load()
	return s
}

func (s *Store) SetClockForTest(fn func() time.Time) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if fn == nil {
		s.nowFn = time.Now
		return
	}
	s.nowFn = fn
}

func (s *Store) load() {
	if s.dataPath == "" {
		return
	}
	raw, err := os.ReadFile(s.dataPath)
	if err != nil {
		return
	}
	var loaded persistedState
	if err := json.Unmarshal(raw, &loaded); err != nil || loaded.Clients == nil {
		return
	}
	for id, rec := range loaded.Clients {
		if rec == nil {
			continue
		}
		if rec.Days == nil {
			rec.Days = make(map[string]dayBucket)
		}
		rec.SeenSet = make(map[string]bool, len(rec.SeenOrder))
		for _, sid := range rec.SeenOrder {
			rec.SeenSet[sid] = true
		}
		s.clients[id] = rec
	}
}

func (s *Store) persistLocked() {
	if s.dataPath == "" {
		return
	}
	dir := filepath.Dir(s.dataPath)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return
	}
	snapshot := persistedState{Clients: s.clients}
	bytes, err := json.Marshal(snapshot)
	if err != nil {
		return
	}
	tmp := s.dataPath + ".tmp"
	if err := os.WriteFile(tmp, bytes, 0o600); err != nil {
		return
	}
	_ = os.Rename(tmp, s.dataPath)
}

func clampOffset(offsetMin int) int {
	if offsetMin < -720 {
		return -720
	}
	if offsetMin > 840 {
		return 840
	}
	return offsetMin
}

func localToday(now time.Time, tzOffsetMin int) time.Time {
	offset := clampOffset(tzOffsetMin)
	loc := time.FixedZone("client", offset*60)
	localNow := now.In(loc)
	return time.Date(localNow.Year(), localNow.Month(), localNow.Day(), 0, 0, 0, 0, time.UTC)
}

func resolveLocalDate(now time.Time, requested string, tzOffsetMin int) (string, error) {
	computed := localToday(now, tzOffsetMin)
	if strings.TrimSpace(requested) == "" {
		return computed.Format("2006-01-02"), nil
	}
	if !dateRe.MatchString(requested) {
		return "", ErrInvalidDate
	}
	parsed, err := time.Parse("2006-01-02", requested)
	if err != nil {
		return "", ErrInvalidDate
	}
	diffHours := now.UTC().Sub(parsed).Hours()
	// Allow UTC +/- 36h to absorb timezone edges and brief offline queue catch-up within the same/adjacent calendar day.
	if diffHours < -36 || diffHours > 48 {
		return "", ErrInvalidDate
	}
	return parsed.Format("2006-01-02"), nil
}

func (s *Store) CheckIn(req CheckInRequest) (CheckInResult, error) {
	clientID := strings.TrimSpace(req.ClientID)
	if !clientIDRe.MatchString(clientID) {
		return CheckInResult{}, ErrInvalidClient
	}
	sessionID := strings.TrimSpace(req.SessionID)
	if sessionID == "" || len(sessionID) > 128 {
		return CheckInResult{}, ErrInvalidSession
	}
	if req.ListenedSeconds < 1 || req.ListenedSeconds > MaxSessionSeconds {
		return CheckInResult{}, ErrInvalidSeconds
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	now := s.nowFn()
	dateStr, err := resolveLocalDate(now, req.LocalDate, req.TimezoneOffsetMin)
	if err != nil {
		return CheckInResult{}, err
	}

	rec := s.clients[clientID]
	if rec == nil {
		if len(s.clients) >= MaxTrackedClients {
			return s.summaryLocked(clientID, nil, now, req.TimezoneOffsetMin, dateStr), nil
		}
		rec = &clientRecord{
			Days:    make(map[string]dayBucket),
			SeenSet: make(map[string]bool),
		}
		s.clients[clientID] = rec
	}

	if rec.SeenSet == nil {
		rec.SeenSet = make(map[string]bool)
		for _, sid := range rec.SeenOrder {
			rec.SeenSet[sid] = true
		}
	}

	if rec.SeenSet[sessionID] {
		return CheckInResult{
			Accepted:     true,
			Deduplicated: true,
			Summary:      s.buildSummaryLocked(clientID, rec, now, req.TimezoneOffsetMin),
		}, nil
	}

	rec.SeenSet[sessionID] = true
	rec.SeenOrder = append(rec.SeenOrder, sessionID)
	if len(rec.SeenOrder) > MaxSeenSessions {
		evict := rec.SeenOrder[0]
		rec.SeenOrder = rec.SeenOrder[1:]
		delete(rec.SeenSet, evict)
	}

	bucket := rec.Days[dateStr]
	newSeconds := bucket.Seconds + req.ListenedSeconds
	if newSeconds > MaxSessionSeconds {
		newSeconds = MaxSessionSeconds
	}
	bucket.Seconds = newSeconds
	bucket.CheckIns++
	rec.Days[dateStr] = bucket
	rec.LastActiveAt = now.Unix()

	s.persistLocked()

	return CheckInResult{
		Accepted:     true,
		Deduplicated: false,
		Summary:      s.buildSummaryLocked(clientID, rec, now, req.TimezoneOffsetMin),
	}, nil
}

func (s *Store) summaryLocked(clientID string, rec *clientRecord, now time.Time, tzOffsetMin int, dateStr string) CheckInResult {
	_ = dateStr
	return CheckInResult{
		Accepted: false,
		Summary:  s.buildSummaryLocked(clientID, rec, now, tzOffsetMin),
	}
}

func (s *Store) GetSummary(clientID string, tzOffsetMin int) (Summary, error) {
	cleanID := strings.TrimSpace(clientID)
	if !clientIDRe.MatchString(cleanID) {
		return Summary{}, ErrInvalidClient
	}
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.buildSummaryLocked(cleanID, s.clients[cleanID], s.nowFn(), tzOffsetMin), nil
}

func (s *Store) GetHistory(clientID, month string, tzOffsetMin int) (HistoryResponse, error) {
	cleanID := strings.TrimSpace(clientID)
	if !clientIDRe.MatchString(cleanID) {
		return HistoryResponse{}, ErrInvalidClient
	}
	s.mu.RLock()
	defer s.mu.RUnlock()
	now := s.nowFn()
	today := localToday(now, tzOffsetMin)
	if strings.TrimSpace(month) == "" {
		month = today.Format("2006-01")
	}
	parsedMonth, err := time.Parse("2006-01", month)
	if err != nil {
		return HistoryResponse{}, errors.New("month must match YYYY-MM")
	}

	rec := s.clients[cleanID]
	current, longest, totalDays := s.computeStreaksLocked(rec, today)
	daysInMonth := time.Date(parsedMonth.Year(), parsedMonth.Month()+1, 0, 0, 0, 0, 0, time.UTC).Day()
	days := make([]DayActivity, 0, daysInMonth)
	for d := 1; d <= daysInMonth; d++ {
		dateKey := time.Date(parsedMonth.Year(), parsedMonth.Month(), d, 0, 0, 0, 0, time.UTC).Format("2006-01-02")
		var bucket dayBucket
		if rec != nil {
			bucket = rec.Days[dateKey]
		}
		days = append(days, DayActivity{
			Date:            dateKey,
			ListenedSeconds: bucket.Seconds,
			Qualified:       bucket.Seconds >= s.thresholdSeconds,
			CheckIns:        bucket.CheckIns,
		})
	}

	return HistoryResponse{
		ClientID:           cleanID,
		Month:              parsedMonth.Format("2006-01"),
		CurrentStreak:      current,
		LongestStreak:      longest,
		TotalListeningDays: totalDays,
		ThresholdSeconds:   s.thresholdSeconds,
		Days:               days,
	}, nil
}

func (s *Store) Leaderboard(limit int, tzOffsetMin int) []LeaderboardEntry {
	if limit <= 0 || limit > 50 {
		limit = 10
	}
	s.mu.RLock()
	defer s.mu.RUnlock()
	today := localToday(s.nowFn(), tzOffsetMin)
	entries := make([]LeaderboardEntry, 0, len(s.clients))
	for clientID, rec := range s.clients {
		current, longest, total := s.computeStreaksLocked(rec, today)
		if total == 0 {
			continue
		}
		sum := sha256.Sum256([]byte(clientID))
		tag := strings.ToUpper(hex.EncodeToString(sum[:])[:6])
		entries = append(entries, LeaderboardEntry{
			Handle:             "MRX Listener #" + tag,
			CurrentStreak:      current,
			LongestStreak:      longest,
			TotalListeningDays: total,
		})
	}
	sort.Slice(entries, func(i, j int) bool {
		if entries[i].CurrentStreak != entries[j].CurrentStreak {
			return entries[i].CurrentStreak > entries[j].CurrentStreak
		}
		if entries[i].LongestStreak != entries[j].LongestStreak {
			return entries[i].LongestStreak > entries[j].LongestStreak
		}
		return entries[i].Handle < entries[j].Handle
	})
	if len(entries) > limit {
		entries = entries[:limit]
	}
	return entries
}

func (s *Store) buildSummaryLocked(clientID string, rec *clientRecord, now time.Time, tzOffsetMin int) Summary {
	today := localToday(now, tzOffsetMin)
	todayKey := today.Format("2006-01-02")
	current, longest, totalDays := s.computeStreaksLocked(rec, today)

	var todaySec int
	if rec != nil {
		todaySec = rec.Days[todayKey].Seconds
	}

	weekDays := make([]DayActivity, 0, 7)
	for offset := -6; offset <= 0; offset++ {
		dKey := today.AddDate(0, 0, offset).Format("2006-01-02")
		var bucket dayBucket
		if rec != nil {
			bucket = rec.Days[dKey]
		}
		weekDays = append(weekDays, DayActivity{
			Date:            dKey,
			ListenedSeconds: bucket.Seconds,
			Qualified:       bucket.Seconds >= s.thresholdSeconds,
			CheckIns:        bucket.CheckIns,
		})
	}

	return Summary{
		ClientID:              clientID,
		CurrentStreak:         current,
		LongestStreak:         longest,
		TotalListeningDays:    totalDays,
		TodayListeningSeconds: todaySec,
		DailyGoalSeconds:      s.dailyGoalSeconds,
		ThresholdSeconds:      s.thresholdSeconds,
		QualifiedToday:        todaySec >= s.thresholdSeconds,
		TodayDate:             todayKey,
		WeekDays:              weekDays,
	}
}

func (s *Store) computeStreaksLocked(rec *clientRecord, today time.Time) (current int, longest int, total int) {
	if rec == nil || len(rec.Days) == 0 {
		return 0, 0, 0
	}
	qualified := make(map[string]bool)
	dates := make([]time.Time, 0, len(rec.Days))
	for dateStr, bucket := range rec.Days {
		if bucket.Seconds < s.thresholdSeconds {
			continue
		}
		parsed, err := time.Parse("2006-01-02", dateStr)
		if err != nil {
			continue
		}
		qualified[dateStr] = true
		dates = append(dates, parsed)
	}
	total = len(dates)
	if total == 0 {
		return 0, 0, 0
	}
	sort.Slice(dates, func(i, j int) bool { return dates[i].Before(dates[j]) })

	run := 0
	var prev time.Time
	for i, d := range dates {
		if i == 0 || int(d.Sub(prev).Hours()/24+0.5) == 1 {
			run++
		} else {
			run = 1
		}
		if run > longest {
			longest = run
		}
		prev = d
	}

	// Active current streak includes today if qualified, or starts counting backwards from yesterday if today hasn't crossed threshold yet.
	cursor := today
	if !qualified[cursor.Format("2006-01-02")] {
		yesterday := today.AddDate(0, 0, -1)
		if !qualified[yesterday.Format("2006-01-02")] {
			return 0, longest, total
		}
		cursor = yesterday
	}
	for qualified[cursor.Format("2006-01-02")] {
		current++
		cursor = cursor.AddDate(0, 0, -1)
	}
	return current, longest, total
}
