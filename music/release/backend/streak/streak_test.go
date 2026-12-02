package streak

import (
	"path/filepath"
	"testing"
	"time"
)

func TestStreakLifecycleAndDeduplication(t *testing.T) {
	tempPath := filepath.Join(t.TempDir(), "streaks.json")
	store := NewStore(60, 900, tempPath)
	base := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	store.SetClockForTest(func() time.Time { return base })

	// 1. Sub-threshold session must NOT qualify a day.
	res, err := store.CheckIn(CheckInRequest{
		ClientID:        "device-alpha-01",
		SessionID:       "sess-1",
		ListenedSeconds: 30,
	})
	if err != nil {
		t.Fatalf("check-in 1 error: %v", err)
	}
	if res.Summary.QualifiedToday || res.Summary.CurrentStreak != 0 || res.Summary.TotalListeningDays != 0 {
		t.Fatalf("expected sub-threshold session not to qualify, got %+v", res.Summary)
	}

	// 2. Duplicate sessionId retry must be idempotent and NOT add another 30s!
	dup, err := store.CheckIn(CheckInRequest{
		ClientID:        "device-alpha-01",
		SessionID:       "sess-1",
		ListenedSeconds: 30,
	})
	if err != nil || !dup.Deduplicated || dup.Summary.TodayListeningSeconds != 30 {
		t.Fatalf("expected deduplication at 30s, got %+v err=%v", dup, err)
	}

	// 3. Qualifying addition pushes day 1 across threshold (30 + 45 = 75s).
	res2, err := store.CheckIn(CheckInRequest{
		ClientID:        "device-alpha-01",
		SessionID:       "sess-2",
		ListenedSeconds: 45,
	})
	if err != nil {
		t.Fatalf("check-in 2 error: %v", err)
	}
	if !res2.Summary.QualifiedToday || res2.Summary.CurrentStreak != 1 || res2.Summary.LongestStreak != 1 {
		t.Fatalf("expected streak=1 after qualifying, got %+v", res2.Summary)
	}

	// 4. Consecutive day (Dec 2) extends streak to 2.
	day2 := base.Add(24 * time.Hour)
	store.SetClockForTest(func() time.Time { return day2 })
	res3, err := store.CheckIn(CheckInRequest{
		ClientID:        "device-alpha-01",
		SessionID:       "sess-3",
		ListenedSeconds: 120,
	})
	if err != nil {
		t.Fatalf("day 2 check-in error: %v", err)
	}
	if res3.Summary.CurrentStreak != 2 || res3.Summary.LongestStreak != 2 || res3.Summary.TotalListeningDays != 2 {
		t.Fatalf("expected streak=2 on consecutive day, got %+v", res3.Summary)
	}

	// 5. Persistence reload keeps totals intact across restarts.
	reloaded := NewStore(60, 900, tempPath)
	reloaded.SetClockForTest(func() time.Time { return day2 })
	sum, err := reloaded.GetSummary("device-alpha-01", 0)
	if err != nil || sum.CurrentStreak != 2 || sum.LongestStreak != 2 {
		t.Fatalf("reloaded store mismatch: %+v err=%v", sum, err)
	}

	// 6. Skipping a day (Dec 4) resets current streak until re-qualified, keeping longest=2.
	day4 := base.Add(72 * time.Hour)
	reloaded.SetClockForTest(func() time.Time { return day4 })
	sumAfterGap, err := reloaded.GetSummary("device-alpha-01", 0)
	if err != nil {
		t.Fatalf("summary after gap error: %v", err)
	}
	if sumAfterGap.CurrentStreak != 0 || sumAfterGap.LongestStreak != 2 || sumAfterGap.TotalListeningDays != 2 {
		t.Fatalf("expected current=0 longest=2 after gap, got %+v", sumAfterGap)
	}
}

func TestStreakRejectsForgedDatesAndBounds(t *testing.T) {
	store := NewStore(60, 900, "")
	base := time.Date(2026, 12, 2, 12, 0, 0, 0, time.UTC)
	store.SetClockForTest(func() time.Time { return base })

	if _, err := store.CheckIn(CheckInRequest{
		ClientID:        "valid-client-1",
		SessionID:       "s1",
		ListenedSeconds: 120,
		LocalDate:       "2020-01-01",
	}); err == nil {
		t.Fatalf("expected old localDate to be rejected")
	}

	if _, err := store.CheckIn(CheckInRequest{
		ClientID:        "valid-client-1",
		SessionID:       "s2",
		ListenedSeconds: 999999,
	}); err == nil {
		t.Fatalf("expected out-of-range listenedSeconds to be rejected")
	}
}
