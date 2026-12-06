using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;

namespace GuardianPanic;

public record FocusPresetModel(
    string PresetId,
    string Name,
    int DefaultDurationMinutes,
    bool FeedRemindersEnabled,
    bool IsWindDown = false,
    bool IsBuiltIn = true);

public record QuickCaptureItem(
    string CaptureUuid,
    string Text,
    string DayKey,
    string? SessionUuid,
    string? SessionTaskTitle,
    string Status = "OPEN"); // OPEN, CONVERTED_TO_TASK, HANDLED

public record FocusIntervalItem(
    long StartEpochMs,
    long EndEpochMs,
    string Kind); // FOCUSED, PAUSED

public record SavedFocusSessionItem(
    string SessionUuid,
    string PresetId,
    string PresetName,
    string TaskTitle,
    string ResumeNote,
    long FocusedDurationMs,
    long PausedDurationMs,
    string PrimaryDayKey,
    long StartedAtEpochMs,
    long EndedAtEpochMs);

public class PersonalDashboardState
{
    public string TimeZoneId { get; set; } = "Asia/Kolkata";
    public bool AutoJoinSharedSessions { get; set; } = false;
    public string? PairedDeviceId { get; set; }
    public string? PairedDeviceName { get; set; }
    public List<FocusPresetModel> Presets { get; set; } = DefaultPresets();
    public List<QuickCaptureItem> Inbox { get; set; } = new();
    public List<SavedFocusSessionItem> Sessions { get; set; } = new();

    public static List<FocusPresetModel> DefaultPresets() => new()
    {
        new("preset-study", "Study", 25, true, false, true),
        new("preset-work", "Work", 45, true, false, true),
        new("preset-fitness", "Fitness", 30, false, false, true),
        new("preset-personal", "Personal", 20, true, false, true),
        new("preset-wind-down", "Wind-down", 45, true, true, true)
    };
}

/// <summary>
/// Portable Windows Personal Dashboard Focus &amp; Quick Capture Engine.
/// Shares identical preset, mid-session Quick Capture, interval-union, and anti-revival rules with Android.
/// </summary>
public class PersonalFocusEngine
{
    private readonly Func<long> _nowEpochMs;
    private readonly HashSet<string> _leftSessionUuids = new(StringComparer.Ordinal);
    private long _lastTickEpochMs;

    public PersonalDashboardState Store { get; private set; } = new();
    public string? ActiveSessionUuid { get; private set; }
    public FocusPresetModel? ActivePreset { get; private set; }
    public string ActiveTaskTitle { get; private set; } = "";
    public string ActiveResumeNote { get; private set; } = "";
    public bool IsRunning { get; private set; }
    public bool IsPaused { get; private set; }
    public long PlannedDurationMs { get; private set; }
    public long FocusedElapsedMs { get; private set; }
    public long PausedElapsedMs { get; private set; }
    public long StartedAtEpochMs { get; private set; }
    public List<FocusIntervalItem> ActiveIntervals { get; } = new();

    public PersonalFocusEngine(Func<long>? clockNowEpochMs = null)
    {
        _nowEpochMs = clockNowEpochMs ?? (() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
    }

    public static bool IsWindowsBlurModelAvailable()
    {
        string baseDir = AppContext.BaseDirectory;
        string[] candidates = new[]
        {
            Path.Combine(baseDir, "nudenet_320n.onnx"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GuardianPanic", "nudenet_320n.onnx")
        };
        return candidates.Any(File.Exists);
    }

    public bool StartSession(
        FocusPresetModel preset,
        string taskTitle,
        int? customDurationMinutes = null,
        string resumeNote = "",
        bool replaceExisting = false)
    {
        if ((IsRunning || IsPaused) && !replaceExisting)
            return false;

        if ((IsRunning || IsPaused) && replaceExisting)
            EndSessionEarly("2026-12-06");

        long now = _nowEpochMs();
        ActiveSessionUuid = Guid.NewGuid().ToString();
        ActivePreset = preset;
        ActiveTaskTitle = string.IsNullOrWhiteSpace(taskTitle) ? preset.Name : taskTitle.Trim();
        ActiveResumeNote = resumeNote.Trim();
        PlannedDurationMs = Math.Clamp(customDurationMinutes ?? preset.DefaultDurationMinutes, 1, 480) * 60_000L;
        FocusedElapsedMs = 0;
        PausedElapsedMs = 0;
        StartedAtEpochMs = now;
        _lastTickEpochMs = now;
        ActiveIntervals.Clear();
        IsRunning = true;
        IsPaused = false;
        return true;
    }

    public void Tick()
    {
        if (!IsRunning && !IsPaused) return;
        long now = _nowEpochMs();
        long delta = Math.Max(0, now - _lastTickEpochMs);
        if (delta <= 0) return;

        if (IsRunning)
        {
            FocusedElapsedMs += delta;
            ActiveIntervals.Add(new FocusIntervalItem(_lastTickEpochMs, now, "FOCUSED"));
        }
        else if (IsPaused)
        {
            PausedElapsedMs += delta;
            ActiveIntervals.Add(new FocusIntervalItem(_lastTickEpochMs, now, "PAUSED"));
        }
        _lastTickEpochMs = now;
    }

    public void Pause()
    {
        if (!IsRunning) return;
        Tick();
        IsRunning = false;
        IsPaused = true;
    }

    public void Resume()
    {
        if (!IsPaused) return;
        Tick();
        IsPaused = false;
        IsRunning = true;
    }

    /// <summary>
    /// Saves a Quick Capture offline to the Inbox without pausing or resetting an active timer.
    /// </summary>
    public QuickCaptureItem SaveQuickCapture(string text, string dayKey)
    {
        if (string.IsNullOrWhiteSpace(text))
            throw new ArgumentException("Quick Capture text cannot be empty.");

        Tick();
        var item = new QuickCaptureItem(
            Guid.NewGuid().ToString(),
            text.Trim(),
            dayKey,
            (IsRunning || IsPaused) ? ActiveSessionUuid : null,
            (IsRunning || IsPaused) ? ActiveTaskTitle : null,
            "OPEN");
        Store.Inbox.Insert(0, item);
        return item;
    }

    public SavedFocusSessionItem? FinishSession(string primaryDayKey, string? updatedWhereILeftOffNote = null)
    {
        if (ActiveSessionUuid == null || ActivePreset == null) return null;
        Tick();
        if (updatedWhereILeftOffNote != null)
            ActiveResumeNote = updatedWhereILeftOffNote.Trim();

        var saved = new SavedFocusSessionItem(
            ActiveSessionUuid,
            ActivePreset.PresetId,
            ActivePreset.Name,
            ActiveTaskTitle,
            ActiveResumeNote,
            FocusedElapsedMs,
            PausedElapsedMs,
            primaryDayKey,
            StartedAtEpochMs,
            _nowEpochMs());

        Store.Sessions.Insert(0, saved);
        ClearActive();
        return saved;
    }

    public SavedFocusSessionItem? EndSessionEarly(string primaryDayKey)
    {
        return FinishSession(primaryDayKey);
    }

    public bool JoinSharedSession(
        string remoteSessionUuid,
        FocusPresetModel preset,
        string taskTitle,
        long startedAtEpochMs,
        long plannedDurationMs)
    {
        long now = _nowEpochMs();
        if (_leftSessionUuids.Contains(remoteSessionUuid))
            return false;
        if (now >= startedAtEpochMs + plannedDurationMs)
            return false;
        if ((IsRunning || IsPaused) && ActiveSessionUuid != remoteSessionUuid)
            return false;

        ActiveSessionUuid = remoteSessionUuid;
        ActivePreset = preset;
        ActiveTaskTitle = taskTitle;
        StartedAtEpochMs = startedAtEpochMs;
        PlannedDurationMs = plannedDurationMs;
        FocusedElapsedMs = Math.Max(0, now - startedAtEpochMs);
        PausedElapsedMs = 0;
        _lastTickEpochMs = now;
        IsRunning = true;
        IsPaused = false;
        return true;
    }

    public void LeaveSharedSessionLocally(string primaryDayKey)
    {
        if (ActiveSessionUuid != null)
            _leftSessionUuids.Add(ActiveSessionUuid);
        EndSessionEarly(primaryDayKey);
    }

    public static long ComputeIntervalUnionMillis(IEnumerable<(long StartMs, long EndMs)> intervals)
    {
        var sorted = intervals
            .Where(i => i.EndMs > i.StartMs)
            .OrderBy(i => i.StartMs)
            .ToList();
        if (sorted.Count == 0) return 0;

        long total = 0;
        var cur = sorted[0];
        for (int i = 1; i < sorted.Count; i++)
        {
            var next = sorted[i];
            if (next.StartMs <= cur.EndMs)
            {
                cur = (cur.StartMs, Math.Max(cur.EndMs, next.EndMs));
            }
            else
            {
                total += cur.EndMs - cur.StartMs;
                cur = next;
            }
        }
        total += cur.EndMs - cur.StartMs;
        return total;
    }

    public void SaveToDisk(string? customPath = null)
    {
        string path = customPath ?? GetDefaultStorePath();
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        string json = JsonSerializer.Serialize(Store, new JsonSerializerOptions { WriteIndented = true });
        File.WriteAllText(path, json);
    }

    public void LoadFromDisk(string? customPath = null)
    {
        string path = customPath ?? GetDefaultStorePath();
        if (!File.Exists(path)) return;
        var loaded = JsonSerializer.Deserialize<PersonalDashboardState>(File.ReadAllText(path));
        if (loaded != null) Store = loaded;
    }

    private static string GetDefaultStorePath() =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GuardianPanic", "personal_dashboard.json");

    private void ClearActive()
    {
        ActiveSessionUuid = null;
        ActivePreset = null;
        ActiveTaskTitle = "";
        IsRunning = false;
        IsPaused = false;
    }
}
