using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows;
using System.Windows.Forms;
using System.Windows.Threading;
using Microsoft.Win32;

namespace GuardianPanic;

public partial class App : System.Windows.Application
{
    private Mutex? _singleInstanceMutex;
    private EventWaitHandle? _showWindowEvent;
    private AppConfig _config = null!;
    private GuardianService _guardian = null!;
    private MobileSyncServer? _mobileSyncServer;
    private ScreenSkinBlurGuard? _skinBlurGuard;
    private MainWindow? _mainWindow;
    private FloatingPanicWidget? _floatingWidget;
    private AffirmationMirrorWindow? _mirrorWindow;
    private NotifyIcon? _trayIcon;

    private readonly List<PanicLockWindow> _activeLockWindows = new();
    private DispatcherTimer? _lockCountdownTimer;
    private DateTime _lockEndTimeUtc;
    private DateTime _lastCountdownTickUtc = DateTime.UtcNow;
    private int _lockTotalSeconds;
    private int _tickPersistenceCounter = 0;
    private DispatcherTimer? _cloudPollTimer;
    private bool _isPollingCloud = false;

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool SetProcessShutdownParameters(uint dwLevel, uint dwFlags);

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);

        if (e.Args.Length >= 2 && e.Args[0].Equals("--capture-preview", StringComparison.OrdinalIgnoreCase))
        {
            string outPath = e.Args[1];
            _config = AppConfig.Load();
            _guardian = new GuardianService(_config);
            var win = new MainWindow(
                _config,
                _guardian,
                (_, _) => { },
                null,
                null,
                "http://192.168.0.5:7788");
            var content = (UIElement)win.Content;
            content.Measure(new System.Windows.Size(1360, 800));
            content.Arrange(new Rect(0, 0, 1360, 800));
            content.UpdateLayout();

            var dv = new System.Windows.Media.DrawingVisual();
            using (var dc = dv.RenderOpen())
            {
                dc.DrawRectangle(new System.Windows.Media.SolidColorBrush(
                    (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#0B0F19")),
                    null,
                    new Rect(0, 0, 1360, 800));
                var vb = new System.Windows.Media.VisualBrush(content);
                dc.DrawRectangle(vb, null, new Rect(0, 0, 1360, 800));
            }

            var rtb = new System.Windows.Media.Imaging.RenderTargetBitmap(1360, 800, 96, 96, System.Windows.Media.PixelFormats.Pbgra32);
            rtb.Render(dv);
            var encoder = new System.Windows.Media.Imaging.PngBitmapEncoder();
            encoder.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(rtb));
            using (var fs = new FileStream(outPath, FileMode.Create, FileAccess.Write))
            {
                encoder.Save(fs);
            }
            Shutdown();
            return;
        }

        if (e.Args.Length >= 3 && e.Args[0].Equals("--test-blur", StringComparison.OrdinalIgnoreCase))
        {
            ScreenSkinBlurGuard.RunOfflineBlurTest(e.Args[1], e.Args[2]);
            Shutdown();
            return;
        }

        bool isBackgroundBoot = e.Args.Any(a => a.Equals("--background", StringComparison.OrdinalIgnoreCase));
        _singleInstanceMutex = new Mutex(true, "GuardianPanic_SingleInstance_Mutex", out bool createdNew);
        if (!createdNew)
        {
            if (!isBackgroundBoot)
            {
                try
                {
                    using var evt = EventWaitHandle.OpenExisting("GuardianPanic_ShowWindow_Event");
                    evt.Set();
                }
                catch { }
            }
            Shutdown();
            return;
        }

        _showWindowEvent = new EventWaitHandle(false, EventResetMode.AutoReset, "GuardianPanic_ShowWindow_Event");
        ThreadPool.RegisterWaitForSingleObject(_showWindowEvent, (_, _) =>
        {
            Dispatcher.BeginInvoke(ShowDashboardWindow);
        }, null, -1, false);

        // Highest priority notification before shutdown
        try { SetProcessShutdownParameters(0x3FF, 0); } catch { }

        SystemEvents.SessionEnding += SystemEvents_SessionEnding;
        SystemEvents.PowerModeChanged += SystemEvents_PowerModeChanged;
        DispatcherUnhandledException += (_, args) =>
        {
            try
            {
                File.AppendAllText(
                    Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GuardianPanic", "crash.log"),
                    $"[{DateTime.Now}] DispatcherUnhandledException: {args.Exception}\r\n");
            }
            catch { }
            args.Handled = true;
        };
        AppDomain.CurrentDomain.UnhandledException += (_, args) =>
        {
            try
            {
                File.AppendAllText(
                    Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GuardianPanic", "crash.log"),
                    $"[{DateTime.Now}] UnhandledException: {args.ExceptionObject}\r\n");
            }
            catch { }
        };

        _config = AppConfig.Load();

        // Ensure core requested keywords are explicitly in CustomKeywords too so user sees them in their dashboard list
        string[] coreUserKeywords = new[] { "hentai", "porn", "russian sex", "xxx" };
        bool addedAny = false;
        foreach (string kw in coreUserKeywords)
        {
            if (!_config.CustomKeywords.Contains(kw, StringComparer.OrdinalIgnoreCase))
            {
                _config.CustomKeywords.Add(kw);
                addedAny = true;
            }
        }
        if (addedAny)
        {
            _config.Save();
        }

        // Save the custom Alliance Shield .ico file to LocalApplicationData so Desktop shortcut uses it
        string icoPath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "GuardianPanic",
            "alliance-shield.ico");
        IconGenerator.SaveShieldIcoFile(icoPath);

        _guardian = new GuardianService(_config);
        _guardian.OnLockRequested += (minutes, reason, isAuto) =>
        {
            Dispatcher.Invoke(() => ActivatePanicLock(minutes, reason, isAuto, recordNewEvent: true));
        };
        _guardian.Start();

        // Start 2-Way Phone Download & Sync API Server on port 7788
        _mobileSyncServer = new MobileSyncServer(
            _config,
            () => _guardian.IsLocked,
            () => _guardian.IsLocked ? Math.Max(0, (int)(_lockEndTimeUtc - DateTime.UtcNow).TotalSeconds) : 0,
            () => _config.ActiveLockReason,
            (mins, reason, isAuto) => Dispatcher.Invoke(() => ActivatePanicLock(mins, reason, isAuto, recordNewEvent: true)),
            blurEnabled => Dispatcher.Invoke(() =>
            {
                _config.EnableLiveSkinImageBlur = blurEnabled;
                _config.Save();
                _skinBlurGuard?.SetEnabled(blurEnabled);
                _mainWindow?.LoadUiFromConfig();
            }));
        _mobileSyncServer.Start();

        // Start Real-Time AI Skin & Revealing Image Blur Shield
        _skinBlurGuard = new ScreenSkinBlurGuard(_config, () => _guardian.IsLocked);
        _skinBlurGuard.Start();
        _skinBlurGuard.SetEnabled(_config.EnableLiveSkinImageBlur);

        // Start 5G Cloud Relay Poll Timer so phone can toggle Blur ON/OFF or add keywords even when not on local Wi-Fi
        _cloudPollTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(4) };
        _cloudPollTimer.Tick += async (_, _) =>
        {
            if (_isPollingCloud) return;
            _isPollingCloud = true;
            try
            {
                using var http = new System.Net.Http.HttpClient { Timeout = TimeSpan.FromSeconds(2.5) };
                string body = await http.GetStringAsync(AppConfig.CloudRelayTopicUrl + "/raw?poll=1&since=30m");
                string? lastLine = body
                    .Split('\n', StringSplitOptions.RemoveEmptyEntries)
                    .Select(l => l.Trim())
                    .LastOrDefault(l => l.StartsWith("SYNC|", StringComparison.OrdinalIgnoreCase));
                if (!string.IsNullOrEmpty(lastLine))
                {
                    foreach (var part in lastLine.Split('|'))
                    {
                        if (part.StartsWith("BLUR=", StringComparison.OrdinalIgnoreCase))
                        {
                            bool blurOn = part.Substring(5).Trim() == "1";
                            if (_config.EnableLiveSkinImageBlur != blurOn)
                            {
                                _config.EnableLiveSkinImageBlur = blurOn;
                                _config.Save();
                                _skinBlurGuard?.SetEnabled(blurOn);
                                _mainWindow?.LoadUiFromConfig();
                            }
                        }
                    }
                }
            }
            catch { }
            finally { _isPollingCloud = false; }
        };
        _cloudPollTimer.Start();

        SetupSystemTray();

        _mainWindow = new MainWindow(
            _config,
            _guardian,
            (mins, reason) => ActivatePanicLock(mins, reason, isAuto: false, recordNewEvent: true),
            ShowMirrorWindow,
            enabled => _skinBlurGuard?.SetEnabled(enabled),
            _mobileSyncServer.GetPhoneAppUrl());

        _floatingWidget = new FloatingPanicWidget(
            _config,
            (mins, reason) => ActivatePanicLock(mins, reason, isAuto: false, recordNewEvent: true),
            ShowDashboardWindow,
            ShowMirrorWindow);
        if (!_config.HideFloatingPetWidget)
        {
            _floatingWidget.Show();
        }

        // Check if an active lock was interrupted by a power-off, hard reset, or reboot!
        // Because we persist ActiveLockRemainingSeconds every second, even if the user powered off for hours,
        // the exact remaining lock countdown resumes the instant Windows boots back up!
        if (_config.IsCurrentlyLocked && _config.ActiveLockRemainingSeconds > 5)
        {
            int remainingSecs = _config.ActiveLockRemainingSeconds;
            int totalSecs = Math.Max(remainingSecs, _config.ActiveLockTotalSeconds);
            DateTime resumedEndUtc = DateTime.UtcNow.AddSeconds(remainingSecs);
            _config.ActiveLockEndTimeUtc = resumedEndUtc;
            _config.Save();
            ResumePanicLock(resumedEndUtc, totalSecs, _config.ActiveLockReason + " (Resumed After Power-On)");
        }
        else if (_config.ActiveLockEndTimeUtc.HasValue && _config.ActiveLockEndTimeUtc.Value > DateTime.UtcNow)
        {
            TimeSpan remaining = _config.ActiveLockEndTimeUtc.Value - DateTime.UtcNow;
            int totalSecs = Math.Max((int)remaining.TotalSeconds, _config.ActiveLockTotalSeconds);
            ResumePanicLock(_config.ActiveLockEndTimeUtc.Value, totalSecs, _config.ActiveLockReason);
        }
        else
        {
            if (_config.IsCurrentlyLocked || _config.ActiveLockEndTimeUtc.HasValue)
            {
                _config.IsCurrentlyLocked = false;
                _config.ActiveLockRemainingSeconds = 0;
                _config.ActiveLockEndTimeUtc = null;
                _config.Save();
            }

            if (!isBackgroundBoot)
            {
                _mainWindow.Show();
                _mainWindow.Activate();
                _mainWindow.Topmost = true;
                _mainWindow.Focus();
            }
        }
    }

    private void SystemEvents_SessionEnding(object sender, SessionEndingEventArgs e)
    {
        if (_guardian.IsLocked)
        {
            // Persist exact remaining seconds and attempt to cancel soft shutdown while locked
            TimeSpan rem = _lockEndTimeUtc - DateTime.UtcNow;
            _config.IsCurrentlyLocked = true;
            _config.ActiveLockRemainingSeconds = Math.Max(10, (int)rem.TotalSeconds);
            _config.Save();
            e.Cancel = true;
        }
    }

    private void SystemEvents_PowerModeChanged(object sender, PowerModeChangedEventArgs e)
    {
        Dispatcher.BeginInvoke(() =>
        {
            if (e.Mode == PowerModes.Suspend)
            {
                if (_guardian.IsLocked)
                {
                    TimeSpan rem = _lockEndTimeUtc - DateTime.UtcNow;
                    _config.IsCurrentlyLocked = true;
                    _config.ActiveLockRemainingSeconds = Math.Max(10, (int)rem.TotalSeconds);
                    _config.Save();
                }
            }
            else if (e.Mode == PowerModes.Resume)
            {
                // Re-install low-level keyboard hook & startup policies after waking from Sleep / Hibernate / Fast Startup
                _guardian.RefreshHooksAndPolicies();
                _lastCountdownTickUtc = DateTime.UtcNow;

                if (_guardian.IsLocked && _config.ActiveLockRemainingSeconds > 0)
                {
                    // Prevent bypassing lock by closing laptop lid (sleeping through the timer)
                    _lockEndTimeUtc = DateTime.UtcNow.AddSeconds(_config.ActiveLockRemainingSeconds);
                    _config.ActiveLockEndTimeUtc = _lockEndTimeUtc;
                    _config.Save();
                    UpdateAllLockWindows();
                    foreach (var win in _activeLockWindows)
                    {
                        try
                        {
                            win.Topmost = true;
                            win.Activate();
                        }
                        catch { }
                    }
                }
            }
        });
    }

    private void SetupSystemTray()
    {
        _trayIcon = new NotifyIcon
        {
            Icon = IconGenerator.CreateAllianceShieldIcon(),
            Visible = true,
            Text = "Alliance Shield Pet & Panic Guardian (Ctrl+Shift+P)"
        };

        var menu = new ContextMenuStrip();
        menu.Items.Add("⚡ Lock 5 Minutes", null, (_, _) => Dispatcher.Invoke(() => ActivatePanicLock(5, "Tray 5-Minute Panic Lock", false, true)));
        menu.Items.Add("🛡 Lock 15 Minutes", null, (_, _) => Dispatcher.Invoke(() => ActivatePanicLock(15, "Tray 15-Minute Panic Lock", false, true)));
        menu.Items.Add("🔒 Lock 30 Minutes", null, (_, _) => Dispatcher.Invoke(() => ActivatePanicLock(30, "Tray 30-Minute Panic Lock", false, true)));
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("🔓 Emergency Unlock Phone Now (Wi-Fi + 5G)", null, (_, _) => Dispatcher.Invoke(() =>
        {
            _config.PhoneUnlockToken = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            _config.Save();
            _config.PublishPhoneSyncToCloud();
        }));
        menu.Items.Add("📷 Open Camera Affirmation Mirror", null, (_, _) => Dispatcher.Invoke(ShowMirrorWindow));
        menu.Items.Add("🌫 Toggle AI Image Blur (ON / OFF)", null, (_, _) => Dispatcher.Invoke(() =>
        {
            _config.EnableLiveSkinImageBlur = !_config.EnableLiveSkinImageBlur;
            _config.Save();
            _skinBlurGuard?.SetEnabled(_config.EnableLiveSkinImageBlur);
            _mainWindow?.LoadUiFromConfig();
        }));
        menu.Items.Add("⚙ Open Guardian Command Center", null, (_, _) => Dispatcher.Invoke(ShowDashboardWindow));
        menu.Items.Add("📌 Show Circular Shield Pet", null, (_, _) => Dispatcher.Invoke(() =>
        {
            _config.HideFloatingPetWidget = false;
            _config.Save();
            _floatingWidget?.CollapseToCircle();
            _floatingWidget?.Show();
        }));
        menu.Items.Add("🙈 Hide Circular Shield Pet", null, (_, _) => Dispatcher.Invoke(() =>
        {
            _config.HideFloatingPetWidget = true;
            _config.Save();
            _floatingWidget?.Hide();
        }));

        _trayIcon.ContextMenuStrip = menu;
        _trayIcon.DoubleClick += (_, _) => Dispatcher.Invoke(ShowDashboardWindow);
    }

    private void ShowMirrorWindow()
    {
        if (_guardian.IsLocked)
            return;

        if (_mirrorWindow != null && _mirrorWindow.IsLoaded)
        {
            _mirrorWindow.Activate();
            return;
        }

        _mirrorWindow = new AffirmationMirrorWindow(_config);
        _mirrorWindow.Show();
        _mirrorWindow.Activate();
    }

    private void ShowDashboardWindow()
    {
        if (_guardian.IsLocked)
            return;

        if (_mainWindow == null)
            return;

        _mainWindow.LoadUiFromConfig();
        _mainWindow.Show();
        if (_mainWindow.WindowState == WindowState.Minimized)
            _mainWindow.WindowState = WindowState.Normal;
        _mainWindow.Activate();
    }

    public void ActivatePanicLock(int durationMinutes, string reason, bool isAuto, bool recordNewEvent)
    {
        if (_guardian.IsLocked)
            return;

        int totalSeconds = durationMinutes * 60;
        DateTime endTimeUtc = DateTime.UtcNow.AddSeconds(totalSeconds);

        if (recordNewEvent)
        {
            _config.UrgesDefeatedCount += 1;
            _config.History.Add(new TriggerEvent
            {
                Timestamp = DateTime.Now,
                Reason = reason,
                DurationMinutes = durationMinutes,
                WasAutoTriggered = isAuto
            });
        }

        _config.IsCurrentlyLocked = true;
        _config.ActiveLockRemainingSeconds = totalSeconds;
        _config.ActiveLockEndTimeUtc = endTimeUtc;
        _config.ActiveLockReason = reason;
        _config.ActiveLockTotalSeconds = totalSeconds;
        _config.Save();

        ResumePanicLock(endTimeUtc, totalSeconds, reason);
    }

    private void ResumePanicLock(DateTime endTimeUtc, int totalSeconds, string reason)
    {
        _lockEndTimeUtc = endTimeUtc;
        _lastCountdownTickUtc = DateTime.UtcNow;
        _lockTotalSeconds = totalSeconds;
        _guardian.SetLockState(true);

        if (_mirrorWindow != null && _mirrorWindow.IsLoaded)
        {
            try { _mirrorWindow.Close(); } catch { }
        }
        _mainWindow?.Hide();
        _floatingWidget?.Hide();

        _activeLockWindows.Clear();
        var screens = Screen.AllScreens;
        if (screens.Length == 0)
        {
            var bounds = new Rect(0, 0, SystemParameters.PrimaryScreenWidth, SystemParameters.PrimaryScreenHeight);
            var win = new PanicLockWindow(_config, reason, true, bounds, ExtendActiveLock);
            _activeLockWindows.Add(win);
            win.Show();
            win.Activate();
        }
        else
        {
            foreach (var screen in screens)
            {
                var b = screen.Bounds;
                var rect = new Rect(b.Left, b.Top, b.Width, b.Height);
                var win = new PanicLockWindow(_config, reason, screen.Primary, rect, ExtendActiveLock);
                _activeLockWindows.Add(win);
                win.Show();
                win.WindowState = WindowState.Maximized;
                win.Activate();
            }
        }

        _lockCountdownTimer?.Stop();
        _lockCountdownTimer = new DispatcherTimer
        {
            Interval = TimeSpan.FromMilliseconds(250)
        };
        _lockCountdownTimer.Tick += LockCountdownTimer_Tick;
        _lockCountdownTimer.Start();
        UpdateAllLockWindows();
    }

    private void ExtendActiveLock(int extraMinutes)
    {
        if (!_guardian.IsLocked) return;
        _lockEndTimeUtc = _lockEndTimeUtc.AddMinutes(extraMinutes);
        _lockTotalSeconds += extraMinutes * 60;
        TimeSpan rem = _lockEndTimeUtc - DateTime.UtcNow;
        _config.IsCurrentlyLocked = true;
        _config.ActiveLockRemainingSeconds = Math.Max(1, (int)rem.TotalSeconds);
        _config.ActiveLockEndTimeUtc = _lockEndTimeUtc;
        _config.ActiveLockTotalSeconds = _lockTotalSeconds;
        _config.Save();
        UpdateAllLockWindows();
    }

    private void LockCountdownTimer_Tick(object? sender, EventArgs e)
    {
        DateTime now = DateTime.UtcNow;
        double deltaSecs = (now - _lastCountdownTickUtc).TotalSeconds;
        _lastCountdownTickUtc = now;

        // If laptop slept/hibernated or user changed system clock (> 3.5s jump on a 250ms timer),
        // restore the exact saved awake remaining seconds so sleeping/clock-tampering never skips a lock!
        if ((deltaSecs > 3.5 || deltaSecs < -0.5) && _config.ActiveLockRemainingSeconds > 2)
        {
            _lockEndTimeUtc = now.AddSeconds(_config.ActiveLockRemainingSeconds);
            _config.ActiveLockEndTimeUtc = _lockEndTimeUtc;
            _config.Save();
        }

        TimeSpan remaining = _lockEndTimeUtc - now;
        if (remaining <= TimeSpan.Zero)
        {
            CompleteAndUnlock();
            return;
        }

        // Save remaining lock seconds to disk every 2 seconds so even if the user holds the physical power button
        // to turn off the laptop, turning the laptop back on resumes the exact remaining timer!
        _tickPersistenceCounter++;
        if (_tickPersistenceCounter % 8 == 0)
        {
            _config.IsCurrentlyLocked = true;
            _config.ActiveLockRemainingSeconds = Math.Max(1, (int)remaining.TotalSeconds);
            _config.Save();
        }

        UpdateAllLockWindows();
    }

    private void UpdateAllLockWindows()
    {
        TimeSpan remaining = _lockEndTimeUtc - DateTime.UtcNow;
        foreach (var win in _activeLockWindows)
        {
            win.UpdateCountdown(remaining, _lockTotalSeconds);
            if (!win.IsActive)
            {
                win.Topmost = true;
            }
        }
    }

    private void CompleteAndUnlock()
    {
        _lockCountdownTimer?.Stop();
        _config.IsCurrentlyLocked = false;
        _config.ActiveLockRemainingSeconds = 0;
        _config.ActiveLockEndTimeUtc = null;
        _config.ActiveLockReason = "";
        _config.ActiveLockTotalSeconds = 0;
        _config.Save();

        foreach (var win in _activeLockWindows)
        {
            try { win.ForceUnlockAndClose(); } catch { }
        }
        _activeLockWindows.Clear();

        _guardian.SetLockState(false);
        _floatingWidget?.CollapseToCircle();
        if (!_config.HideFloatingPetWidget)
        {
            _floatingWidget?.Show();
        }
        _mainWindow?.LoadUiFromConfig();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        SystemEvents.SessionEnding -= SystemEvents_SessionEnding;
        SystemEvents.PowerModeChanged -= SystemEvents_PowerModeChanged;
        if (_trayIcon != null)
        {
            _trayIcon.Visible = false;
            _trayIcon.Dispose();
        }
        _skinBlurGuard?.Dispose();
        _mobileSyncServer?.Dispose();
        _guardian?.Dispose();
        _singleInstanceMutex?.Dispose();
        base.OnExit(e);
    }
}
