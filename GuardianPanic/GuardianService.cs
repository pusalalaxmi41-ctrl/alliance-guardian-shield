using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Timers;
using Microsoft.Win32;

namespace GuardianPanic;

public class GuardianService : IDisposable
{
    private readonly AppConfig _config;
    private readonly System.Timers.Timer _monitorTimer;
    private IntPtr _keyboardHookId = IntPtr.Zero;
    private IntPtr _hotkeyWindowHandle = IntPtr.Zero;
    private LowLevelKeyboardProc? _keyboardProcDelegate;
    private readonly StringBuilder _typedBuffer = new(128);
    private DateTime _lastKeystrokeUtc = DateTime.UtcNow;
    private int _autoStrikeCount = 0;
    private DateTime _lastStrikeTimeUtc = DateTime.MinValue;
    private int _selfHealTickCounter = 0;

    public bool IsLocked { get; private set; } = false;
    public event Action<int, string, bool>? OnLockRequested;

    private static readonly HashSet<string> BrowserProcessNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "msedge", "chrome", "brave", "firefox", "opera", "vivaldi", "arc", "iexplore",
        "tor", "duckduckgo", "waterfox", "librewolf", "palemoon", "maxthon",
        "ucbrowser", "yandex", "thorium", "chromium", "island", "sidekick"
    };

    private static readonly string[] BrowserGuestOrPrivateMarkers = new[]
    {
        "inprivate",
        "incognito",
        "guest - microsoft edge",
        "guest - google chrome",
        "guest - brave",
        "[inprivate]",
        "private browsing",
        "private window",
        "guest profile"
    };

    public GuardianService(AppConfig config)
    {
        _config = config;
        _monitorTimer = new System.Timers.Timer(120);
        _monitorTimer.Elapsed += MonitorTimer_Elapsed;
    }

    public void Start()
    {
        ApplyRegistryPolicies();
        InstallKeyboardHook();
        _monitorTimer.Start();
    }

    public void SetLockState(bool isLocked)
    {
        IsLocked = isLocked;
        if (isLocked)
        {
            CloseOrMinimizeBrowsers(killAll: false);
        }
    }

    public void ApplyRegistryPolicies()
    {
        try
        {
            string? exePath = Process.GetCurrentProcess().MainModule?.FileName;
            if (!string.IsNullOrEmpty(exePath))
            {
                if (_config.AutoStartOnBoot)
                {
                    // 1. Registry HKCU Run key
                    using var runKey = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", writable: true);
                    runKey?.SetValue("GuardianPanic", $"\"{exePath}\" --background");

                    // 2. Windows Startup Folder Shortcut
                    EnsureStartupShortcut(exePath);

                    // 3. Windows Task Scheduler Logon & 1-Minute Watchdog Task
                    EnsureScheduledWatchdogTask(exePath);
                }
                else
                {
                    RestoreAppOwnedStartupSettingsOnly();
                }
            }
        }
        catch
        {
            // Ignore registry/task errors
        }

        if (!_config.EnforceBrowserGuestIncognitoDisable)
            return;

        // Apply Edge, Chrome, and Brave policies under HKCU (works without admin) and HKLM (if elevated)
        ApplyBrowserPolicyHive(Registry.CurrentUser);
        try
        {
            ApplyBrowserPolicyHive(Registry.LocalMachine);
        }
        catch
        {
            // Normal if not running as Administrator
        }
    }

    public static void RestoreAppOwnedStartupSettingsOnly()
    {
        try
        {
            using var runKey = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", writable: true);
            runKey?.DeleteValue("GuardianPanic", throwOnMissingValue: false);

            string startupVbs = System.IO.Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.Startup),
                "GuardianPanicLaunch.vbs");
            if (System.IO.File.Exists(startupVbs))
                System.IO.File.Delete(startupVbs);

            using var p = Process.Start(new ProcessStartInfo
            {
                FileName = "schtasks.exe",
                Arguments = "/Delete /TN \"GuardianPanicShield_Watchdog\" /F",
                CreateNoWindow = true,
                UseShellExecute = false
            });
            p?.WaitForExit(1500);
        }
        catch { }
    }

    private static void EnsureStartupShortcut(string exePath)
    {
        try
        {
            string startupFolder = Environment.GetFolderPath(Environment.SpecialFolder.Startup);
            string vbsPath = System.IO.Path.Combine(startupFolder, "GuardianPanicLaunch.vbs");
            string vbsContent =
                "Set WshShell = CreateObject(\"WScript.Shell\")\r\n" +
                $"WshShell.Run \"\"\"{exePath}\"\" --background\", 0, False\r\n";
            System.IO.File.WriteAllText(vbsPath, vbsContent);
        }
        catch { }
    }

    public void RefreshHooksAndPolicies()
    {
        try
        {
            if (_keyboardHookId != IntPtr.Zero)
            {
                UnhookWindowsHookEx(_keyboardHookId);
                _keyboardHookId = IntPtr.Zero;
            }
            InstallKeyboardHook();
            ApplyRegistryPolicies();
        }
        catch { }
    }

    private static void EnsureScheduledWatchdogTask(string exePath)
    {
        try
        {
            string appDir = System.IO.Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "GuardianPanic");
            System.IO.Directory.CreateDirectory(appDir);

            // VBScript launcher that checks if GuardianPanic.exe is running and launches it completely detached
            string watchdogVbsPath = System.IO.Path.Combine(appDir, "watchdog.vbs");
            string vbsContent =
                "Set objWMIService = GetObject(\"winmgmts:\\\\.\\root\\cimv2\")\r\n" +
                "Set colProcesses = objWMIService.ExecQuery(\"Select * from Win32_Process Where Name = 'GuardianPanic.exe'\")\r\n" +
                "If colProcesses.Count = 0 Then\r\n" +
                "    Set WshShell = CreateObject(\"WScript.Shell\")\r\n" +
                $"    WshShell.Run \"\"\"{exePath}\"\" --background\", 0, False\r\n" +
                "End If\r\n";
            System.IO.File.WriteAllText(watchdogVbsPath, vbsContent);

            // Generate Task Scheduler XML with DisallowStartIfOnBatteries=false and StopIfGoingOnBatteries=false
            // so the 1-minute watchdog works both plugged in and unplugged on laptop battery!
            string xmlPath = System.IO.Path.Combine(appDir, "watchdog_task.xml");
            string taskXml = $@"<?xml version=""1.0"" encoding=""UTF-16""?>
<Task version=""1.3"" xmlns=""http://schemas.microsoft.com/windows/2004/02/mit/task"">
  <Principals>
    <Principal id=""Author"">
      <LogonType>InteractiveToken</LogonType>
    </Principal>
  </Principals>
  <Settings>
    <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>
    <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
    <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>
    <StartWhenAvailable>true</StartWhenAvailable>
    <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>
    <UseUnifiedSchedulingEngine>true</UseUnifiedSchedulingEngine>
  </Settings>
  <Triggers>
    <TimeTrigger>
      <StartBoundary>2026-01-01T00:00:00</StartBoundary>
      <Repetition>
        <Interval>PT1M</Interval>
      </Repetition>
    </TimeTrigger>
  </Triggers>
  <Actions Context=""Author"">
    <Exec>
      <Command>wscript.exe</Command>
      <Arguments>""{watchdogVbsPath}""</Arguments>
    </Exec>
  </Actions>
</Task>";
            System.IO.File.WriteAllText(xmlPath, taskXml, Encoding.Unicode);

            var psiWatchdog = new ProcessStartInfo
            {
                FileName = "schtasks.exe",
                Arguments = $"/Create /TN \"GuardianPanicShield_Watchdog\" /XML \"{xmlPath}\" /F",
                CreateNoWindow = true,
                UseShellExecute = false
            };
            using var p2 = Process.Start(psiWatchdog);
            p2?.WaitForExit(2500);
        }
        catch { }
    }

    private static void ApplyBrowserPolicyHive(RegistryKey root)
    {
        string[] browserPolicyPaths = new[]
        {
            @"SOFTWARE\Policies\Microsoft\Edge",
            @"SOFTWARE\Policies\Google\Chrome",
            @"SOFTWARE\Policies\BraveSoftware\Brave"
        };

        foreach (string path in browserPolicyPaths)
        {
            try
            {
                using var key = root.CreateSubKey(path, writable: true);
                if (key != null)
                {
                    // 1 = Disable InPrivate / Incognito mode
                    key.SetValue("InPrivateModeAvailability", 1, RegistryValueKind.DWord);
                    key.SetValue("IncognitoModeAvailability", 1, RegistryValueKind.DWord);
                    // 0 = Disable Browser Guest Mode & Profile Creation
                    key.SetValue("BrowserGuestModeEnabled", 0, RegistryValueKind.DWord);
                    key.SetValue("BrowserAddPersonEnabled", 0, RegistryValueKind.DWord);
                }
            }
            catch
            {
                // Ignore if permission denied on HKLM
            }
        }

        // Also disable Private Browsing in Mozilla Firefox
        try
        {
            using var ffKey = root.CreateSubKey(@"SOFTWARE\Policies\Mozilla\Firefox", writable: true);
            ffKey?.SetValue("DisablePrivateBrowsing", 1, RegistryValueKind.DWord);
        }
        catch { }
    }

    private void MonitorTimer_Elapsed(object? sender, ElapsedEventArgs e)
    {
        try
        {
            // Self-heal Registry Run key, Startup VBS & Watchdog Task if deleted
            _selfHealTickCounter++;
            if (_selfHealTickCounter % 125 == 0 && _config.AutoStartOnBoot)
            {
                try
                {
                    string? exePath = Process.GetCurrentProcess().MainModule?.FileName;
                    if (!string.IsNullOrEmpty(exePath))
                    {
                        using var runKey = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", writable: true);
                        runKey?.SetValue("GuardianPanic", $"\"{exePath}\" --background");
                        EnsureStartupShortcut(exePath);
                        if (_selfHealTickCounter % 500 == 0)
                        {
                            EnsureScheduledWatchdogTask(exePath);
                        }
                    }
                }
                catch { }
            }

            if (IsLocked)
            {
                // While locked, kill Task Manager if opened and minimize any browser
                KillTaskManagerIfRunning();
                CloseOrMinimizeBrowsers(killAll: false);
                return;
            }

            ScanAllOpenWindows();
        }
        catch
        {
            // Never crash monitoring timer
        }
    }

    private void KillTaskManagerIfRunning()
    {
        try
        {
            foreach (var proc in Process.GetProcessesByName("Taskmgr"))
            {
                try { proc.Kill(); } catch { }
            }
        }
        catch { }
    }

    private void ScanAllOpenWindows()
    {
        var keywords = _config.GetAllKeywords().ToList();

        EnumWindows((hWnd, lParam) =>
        {
            if (!IsWindowVisible(hWnd))
                return true;

            int length = GetWindowTextLength(hWnd);
            if (length <= 0)
                return true;

            var sb = new StringBuilder(length + 1);
            GetWindowText(hWnd, sb, sb.Capacity);
            string title = sb.ToString();
            if (string.IsNullOrWhiteSpace(title))
                return true;

            // Ignore our own Guardian Panic window titles
            if (title.Contains("GUARDIAN PANIC", StringComparison.OrdinalIgnoreCase) ||
                title.Contains("Guardian Command Center", StringComparison.OrdinalIgnoreCase) ||
                title.Contains("Guardian Mirror", StringComparison.OrdinalIgnoreCase) ||
                title.Contains("GUARDIAN PANIC BLUR SHIELD", StringComparison.OrdinalIgnoreCase))
            {
                return true;
            }

            GetWindowThreadProcessId(hWnd, out uint pid);
            string procName = "";
            Process? proc = null;
            try
            {
                proc = Process.GetProcessById((int)pid);
                procName = proc.ProcessName;
            }
            catch
            {
                return true;
            }

            // Skip self
            if (pid == (uint)Environment.ProcessId)
                return true;

            bool isBrowser = BrowserProcessNames.Contains(procName);
            if (!isBrowser)
                return true;

            string lowerTitle = title.ToLowerInvariant();
            if (lowerTitle.Contains("alliance shield") ||
                lowerTitle.Contains("becoming") ||
                lowerTitle.Contains("localhost:7788") ||
                lowerTitle.Contains("192.168.") ||
                lowerTitle.Contains("gofile.io"))
            {
                return true;
            }

            // 1. Check for Guest Mode / InPrivate / Incognito window titles in browsers
            foreach (string marker in BrowserGuestOrPrivateMarkers)
            {
                if (lowerTitle.Contains(marker))
                {
                    HandleViolation(proc, hWnd, $"Blocked Browser Mode Detected ({marker.ToUpperInvariant()})");
                    return false;
                }
            }

            // 2. Check for adult keywords in browser tab/window titles
            foreach (string kw in keywords)
            {
                if (ContainsKeywordBoundary(lowerTitle, kw))
                {
                    HandleViolation(proc, hWnd, "Restricted Content Detected in Browser");
                    return false;
                }
            }

            return true;
        }, IntPtr.Zero);
    }

    private static bool ContainsKeywordBoundary(string text, string keyword)
    {
        if (string.IsNullOrWhiteSpace(keyword) || keyword.Length < 3)
            return false;

        if (CheckBoundaryMatch(text, keyword))
            return true;

        // Also normalize hyphens and underscores to spaces for comparison (e.g. full-body vs full body)
        if (text.Contains('-') || text.Contains('_') || keyword.Contains('-') || keyword.Contains('_'))
        {
            string normText = text.Replace('-', ' ').Replace('_', ' ');
            string normKw = keyword.Replace('-', ' ').Replace('_', ' ');
            if (CheckBoundaryMatch(normText, normKw))
                return true;
        }

        return false;
    }

    private static bool CheckBoundaryMatch(string text, string keyword)
    {
        int index = text.IndexOf(keyword, StringComparison.OrdinalIgnoreCase);
        while (index != -1)
        {
            bool leftOk = index == 0 || !char.IsLetterOrDigit(text[index - 1]);
            int rightIdx = index + keyword.Length;
            bool rightOk = rightIdx >= text.Length
                || !char.IsLetterOrDigit(text[rightIdx])
                || keyword.Equals("porn", StringComparison.OrdinalIgnoreCase);
            if (leftOk && rightOk)
                return true;

            index = text.IndexOf(keyword, index + 1, StringComparison.OrdinalIgnoreCase);
        }
        return false;
    }

    private int GetEscalatedAutoLockMinutes(ref string reason)
    {
        if ((DateTime.UtcNow - _lastStrikeTimeUtc).TotalHours > 12)
        {
            _autoStrikeCount = 0;
        }
        _autoStrikeCount++;
        _lastStrikeTimeUtc = DateTime.UtcNow;

        if (_autoStrikeCount >= 2)
        {
            reason = $"Escalated 30m Lock (Strike #{_autoStrikeCount}) — {reason}";
            return 30;
        }
        reason = $"15m Auto-Panic Lock (Strike #1) — {reason}";
        return Math.Max(15, _config.AutoLockDurationMinutes);
    }

    private void HandleViolation(Process? offendingProcess, IntPtr hWnd, string reason)
    {
        if (IsLocked)
            return;

        try
        {
            if (_config.KillOffendingBrowserOnTrigger && offendingProcess != null)
            {
                string pName = offendingProcess.ProcessName;
                if (BrowserProcessNames.Contains(pName))
                {
                    // Kill all processes of that browser so Guest/InPrivate tabs cannot linger
                    foreach (var p in Process.GetProcessesByName(pName))
                    {
                        try { p.Kill(); } catch { }
                    }
                }
                else
                {
                    // Close the offending window
                    PostMessage(hWnd, WM_CLOSE, IntPtr.Zero, IntPtr.Zero);
                }
            }
        }
        catch { }

        int duration = GetEscalatedAutoLockMinutes(ref reason);
        OnLockRequested?.Invoke(duration, reason, true);
    }

    public void CloseOrMinimizeBrowsers(bool killAll)
    {
        try
        {
            foreach (var proc in Process.GetProcesses())
            {
                try
                {
                    if (BrowserProcessNames.Contains(proc.ProcessName))
                    {
                        if (killAll)
                        {
                            proc.Kill();
                        }
                        else if (proc.MainWindowHandle != IntPtr.Zero)
                        {
                            ShowWindow(proc.MainWindowHandle, SW_MINIMIZE);
                        }
                    }
                }
                catch { }
            }
        }
        catch { }
    }

    private void InstallKeyboardHook()
    {
        if (_keyboardHookId != IntPtr.Zero)
            return;

        _keyboardProcDelegate = KeyboardHookCallback;
        using Process curProcess = Process.GetCurrentProcess();
        using ProcessModule? curModule = curProcess.MainModule;
        IntPtr moduleHandle = GetModuleHandle(curModule?.ModuleName);
        _keyboardHookId = SetWindowsHookEx(WH_KEYBOARD_LL, _keyboardProcDelegate, moduleHandle, 0);
    }

    private IntPtr KeyboardHookCallback(int nCode, IntPtr wParam, IntPtr lParam)
    {
        if (nCode >= 0)
        {
            int msg = wParam.ToInt32();
            bool isKeyDown = (msg == WM_KEYDOWN || msg == WM_SYSKEYDOWN);
            KBDLLHOOKSTRUCT kb = Marshal.PtrToStructure<KBDLLHOOKSTRUCT>(lParam);
            int vkCode = (int)kb.vkCode;

            bool ctrlDown = (GetAsyncKeyState(VK_CONTROL) & 0x8000) != 0;
            bool shiftDown = (GetAsyncKeyState(VK_SHIFT) & 0x8000) != 0;
            bool altDown = (GetAsyncKeyState(VK_MENU) & 0x8000) != 0 || (kb.flags & LLKHF_ALTDOWN) != 0;

            // Global Hotkey: Ctrl + Shift + P -> Immediate 15-minute Panic Lock!
            if (isKeyDown && ctrlDown && shiftDown && vkCode == 0x50) // 'P'
            {
                if (!IsLocked)
                {
                    OnLockRequested?.Invoke(
                        _config.AutoLockDurationMinutes,
                        "Emergency Hotkey Triggered (Ctrl+Shift+P)",
                        false);
                }
                return (IntPtr)1;
            }

            // While locked: strictly block system escape keys (Win keys, Alt+Tab, Alt+Esc, Alt+F4, Ctrl+Esc, Ctrl+Shift+Esc)
            if (IsLocked)
            {
                // Left/Right Windows Key
                if (vkCode == VK_LWIN || vkCode == VK_RWIN)
                    return (IntPtr)1;

                // Alt+Tab, Alt+Esc, Alt+F4, Alt+Space
                if (altDown && (vkCode == VK_TAB || vkCode == VK_ESCAPE || vkCode == VK_F4 || vkCode == VK_SPACE))
                    return (IntPtr)1;

                // Ctrl+Esc (Start menu) or Ctrl+Shift+Esc (Task Manager) or Ctrl+W / Ctrl+T / Ctrl+N
                if (ctrlDown && (vkCode == VK_ESCAPE || (shiftDown && vkCode == VK_ESCAPE)))
                    return (IntPtr)1;
            }
            else if (isKeyDown)
            {
                // Monitor typed characters in real-time when unlocked to catch adult keywords or Guest/InPrivate shortcuts
                // Block Ctrl+Shift+N (Incognito/InPrivate shortcut in Chrome/Edge/Brave) if foreground is a browser!
                if (ctrlDown && shiftDown && (vkCode == 0x4E || vkCode == 0x50)) // Ctrl+Shift+N or Ctrl+Shift+P in Firefox
                {
                    if (IsForegroundBrowser())
                    {
                        string reason = "Attempted to open InPrivate / Incognito Shortcut";
                        int duration = GetEscalatedAutoLockMinutes(ref reason);
                        OnLockRequested?.Invoke(duration, reason, true);
                        return (IntPtr)1;
                    }
                }

                // Note: Ctrl+V / Shift+Insert clipboard paste check removed so normal copy-paste never locks the laptop.

                // If Ctrl or Alt is held (e.g., Ctrl+T new tab, Ctrl+L address bar, Ctrl+A select all, Ctrl+V paste),
                // insert a word boundary space instead of appending the shortcut letter to _typedBuffer!
                if (ctrlDown || altDown)
                {
                    if (_typedBuffer.Length > 0 && _typedBuffer[_typedBuffer.Length - 1] != ' ')
                    {
                        _typedBuffer.Append(' ');
                    }
                }
                else
                {
                    TrackTypedCharacter(vkCode);
                }
            }
        }

        return CallNextHookEx(_keyboardHookId, nCode, wParam, lParam);
    }

    private bool IsForegroundBrowser()
    {
        try
        {
            IntPtr fg = GetForegroundWindow();
            if (fg == IntPtr.Zero) return false;
            GetWindowThreadProcessId(fg, out uint pid);
            using var proc = Process.GetProcessById((int)pid);
            return BrowserProcessNames.Contains(proc.ProcessName);
        }
        catch
        {
            return false;
        }
    }

    private bool CheckClipboardForBlockedKeywords(out string matchedKw)
    {
        matchedKw = "";
        try
        {
            if (System.Windows.Clipboard.ContainsText())
            {
                string clipText = System.Windows.Clipboard.GetText().ToLowerInvariant();
                foreach (string kw in _config.GetAllKeywords())
                {
                    if (ContainsKeywordBoundary(clipText, kw))
                    {
                        matchedKw = kw;
                        try { System.Windows.Clipboard.Clear(); } catch { }
                        return true;
                    }
                }
            }
        }
        catch { }
        return false;
    }

    private void TrackTypedCharacter(int vkCode)
    {
        try
        {
            // Only monitor typed keywords when typing inside a Browser (Chrome, Edge, Brave, Firefox, etc.)
            if (!IsForegroundBrowser())
            {
                return;
            }

            double elapsedSec = (DateTime.UtcNow - _lastKeystrokeUtc).TotalSeconds;
            bool mouseClickedSinceLastKey = (GetAsyncKeyState(0x01) & 0x8001) != 0;
            if (elapsedSec > 12)
            {
                _typedBuffer.Clear();
            }
            else if ((elapsedSec > 1.0 || mouseClickedSinceLastKey) && _typedBuffer.Length > 0 && _typedBuffer[_typedBuffer.Length - 1] != ' ')
            {
                // User paused or clicked mouse (e.g., clicked a search box on Pinterest/YouTube/Chrome) -> insert word separator
                _typedBuffer.Append(' ');
            }
            _lastKeystrokeUtc = DateTime.UtcNow;

            if (vkCode >= 0x41 && vkCode <= 0x5A) // A-Z
            {
                char c = (char)('a' + (vkCode - 0x41));
                _typedBuffer.Append(c);
            }
            else if (vkCode >= 0x30 && vkCode <= 0x39) // 0-9
            {
                char c = (char)('0' + (vkCode - 0x30));
                _typedBuffer.Append(c);
            }
            else if (vkCode == 0xBD) // '-' (hyphen / dash, e.g. full-body)
            {
                _typedBuffer.Append('-');
            }
            else if (vkCode == VK_SPACE || vkCode == VK_RETURN || vkCode == VK_TAB || vkCode == VK_ESCAPE ||
                     vkCode == 0xBE || vkCode == 0xBF || vkCode == 0xBB || (vkCode >= 0x25 && vkCode <= 0x28)) // space, enter, tab, esc, arrows, '.', '/', '+'
            {
                _typedBuffer.Append(' ');
            }
            else if (vkCode == 0x08 && _typedBuffer.Length > 0) // Backspace
            {
                _typedBuffer.Length -= 1;
                return;
            }
            else
            {
                return;
            }

            if (_typedBuffer.Length > 90)
            {
                _typedBuffer.Remove(0, _typedBuffer.Length - 60);
            }

            string currentBuffer = _typedBuffer.ToString();
            foreach (string kw in _config.GetAllKeywords())
            {
                if (ContainsKeywordBoundary(currentBuffer, kw))
                {
                    _typedBuffer.Clear();
                    CloseOrMinimizeBrowsers(killAll: _config.KillOffendingBrowserOnTrigger);
                    string reason = "Restricted Search Input Blocked in Browser";
                    int duration = GetEscalatedAutoLockMinutes(ref reason);
                    OnLockRequested?.Invoke(duration, reason, true);
                    break;
                }
            }
        }
        catch { }
    }

    public void Dispose()
    {
        _monitorTimer.Stop();
        _monitorTimer.Dispose();
        if (_keyboardHookId != IntPtr.Zero)
        {
            UnhookWindowsHookEx(_keyboardHookId);
            _keyboardHookId = IntPtr.Zero;
        }
    }

    #region Win32 P/Invoke

    private const int WH_KEYBOARD_LL = 13;
    private const int WM_KEYDOWN = 0x0100;
    private const int WM_SYSKEYDOWN = 0x0104;
    private const int WM_CLOSE = 0x0010;
    private const int SW_MINIMIZE = 6;
    private const int LLKHF_ALTDOWN = 0x20;

    private const int VK_TAB = 0x09;
    private const int VK_RETURN = 0x0D;
    private const int VK_SHIFT = 0x10;
    private const int VK_CONTROL = 0x11;
    private const int VK_MENU = 0x12; // Alt
    private const int VK_ESCAPE = 0x1B;
    private const int VK_SPACE = 0x20;
    private const int VK_LWIN = 0x5B;
    private const int VK_RWIN = 0x5C;
    private const int VK_F4 = 0x73;

    private delegate IntPtr LowLevelKeyboardProc(int nCode, IntPtr wParam, IntPtr lParam);
    private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

    [StructLayout(LayoutKind.Sequential)]
    private struct KBDLLHOOKSTRUCT
    {
        public uint vkCode;
        public uint scanCode;
        public uint flags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [DllImport("user32.dll", CharSet = CharSet.Auto, SetLastError = true)]
    private static extern IntPtr SetWindowsHookEx(int idHook, LowLevelKeyboardProc lpfn, IntPtr hMod, uint dwThreadId);

    [DllImport("user32.dll", CharSet = CharSet.Auto, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool UnhookWindowsHookEx(IntPtr hhk);

    [DllImport("user32.dll", CharSet = CharSet.Auto, SetLastError = true)]
    private static extern IntPtr CallNextHookEx(IntPtr hhk, int nCode, IntPtr wParam, IntPtr lParam);

    [DllImport("kernel32.dll", CharSet = CharSet.Auto, SetLastError = true)]
    private static extern IntPtr GetModuleHandle(string? lpModuleName);

    [DllImport("user32.dll")]
    private static extern short GetAsyncKeyState(int vKey);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool IsWindowVisible(IntPtr hWnd);

    [DllImport("user32.dll", CharSet = CharSet.Auto, SetLastError = true)]
    private static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

    [DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Auto)]
    private static extern int GetWindowTextLength(IntPtr hWnd);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

    [DllImport("user32.dll")]
    private static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool PostMessage(IntPtr hWnd, uint Msg, IntPtr wParam, IntPtr lParam);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);

    #endregion
}
