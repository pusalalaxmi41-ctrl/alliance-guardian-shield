using System;
using System.IO;
using System.Linq;
using GuardianPanic;
using Xunit;

namespace GuardianPanic.Tests;

public class PersonalFocusEngineTests
{
    [Fact]
    public void LegacyRemoteControl_IsDisabledByDefault()
    {
        var cfg = new AppConfig();
        Assert.False(cfg.EnableLegacyRemoteControl);
        Assert.False(cfg.EnableLiveSkinImageBlur);
    }

    [Fact]
    public void WorkSession_EditAReel_WithMidSessionQuickCapture_KeepsTimerRunningAndSavesBoth()
    {
        long fakeNow = 1_765_020_000_000L;
        var engine = new PersonalFocusEngine(() => fakeNow);
        var workPreset = engine.Store.Presets.First(p => p.PresetId == "preset-work");

        bool started = engine.StartSession(workPreset, "Edit a reel", customDurationMinutes: 30);
        Assert.True(started);
        Assert.True(engine.IsRunning);

        // Advance 10 minutes
        fakeNow += 10 * 60_000L;

        // Capture a follow-up mid-session offline
        var captured = engine.SaveQuickCapture("Send exported reel to drive", "2026-12-06");
        Assert.True(engine.IsRunning);
        Assert.False(engine.IsPaused);
        Assert.Equal("Edit a reel", captured.SessionTaskTitle);
        Assert.Equal("OPEN", captured.Status);

        // Advance 15 more minutes and finish
        fakeNow += 15 * 60_000L;
        var savedSession = engine.FinishSession("2026-12-06", "Rough cut done; add captions next");

        Assert.NotNull(savedSession);
        Assert.Equal(25 * 60_000L, savedSession!.FocusedDurationMs);
        Assert.Equal("Work", savedSession.PresetName);
        Assert.Equal("Edit a reel", savedSession.TaskTitle);
        Assert.Equal("Rough cut done; add captions next", savedSession.ResumeNote);

        // Verify persistence round-trip
        string tempFile = Path.Combine(Path.GetTempPath(), $"guardian_test_{Guid.NewGuid()}.json");
        try
        {
            engine.SaveToDisk(tempFile);
            var reloaded = new PersonalFocusEngine(() => fakeNow);
            reloaded.LoadFromDisk(tempFile);

            Assert.Single(reloaded.Store.Sessions);
            Assert.Single(reloaded.Store.Inbox);
            Assert.Equal("Send exported reel to drive", reloaded.Store.Inbox[0].Text);
        }
        finally
        {
            if (File.Exists(tempFile)) File.Delete(tempFile);
        }
    }

    [Fact]
    public void SharedSession_PreventsRevivalAfterLeavingAndRejectsExpiredSession()
    {
        long fakeNow = 1_765_030_000_000L;
        var engine = new PersonalFocusEngine(() => fakeNow);
        var studyPreset = engine.Store.Presets.First(p => p.PresetId == "preset-study");

        // Expired session is rejected
        bool joinedExpired = engine.JoinSharedSession(
            "expired-uuid",
            studyPreset,
            "Study Maths",
            startedAtEpochMs: fakeNow - 30 * 60_000L,
            plannedDurationMs: 25 * 60_000L);
        Assert.False(joinedExpired);

        // Active shared session joins cleanly
        bool joinedActive = engine.JoinSharedSession(
            "shared-uuid-1",
            studyPreset,
            "Study Maths",
            startedAtEpochMs: fakeNow - 5 * 60_000L,
            plannedDurationMs: 25 * 60_000L);
        Assert.True(joinedActive);
        Assert.True(engine.IsRunning);

        // Leaving locally prevents duplicate/incoming messages from reviving the left session
        engine.LeaveSharedSessionLocally("2026-12-06");
        Assert.False(engine.IsRunning);

        bool revived = engine.JoinSharedSession(
            "shared-uuid-1",
            studyPreset,
            "Study Maths",
            startedAtEpochMs: fakeNow - 5 * 60_000L,
            plannedDurationMs: 25 * 60_000L);
        Assert.False(revived);
    }

    [Fact]
    public void IntervalUnion_CountsOverlappingMultiDeviceMinutesOnce()
    {
        long unionMs = PersonalFocusEngine.ComputeIntervalUnionMillis(new[]
        {
            (0L, 15 * 60_000L),
            (10 * 60_000L, 25 * 60_000L)
        });
        Assert.Equal(25 * 60_000L, unionMs);
    }
}
