using System;
using System.Linq;
using System.Windows;

namespace GuardianPanic;

public partial class MainWindow : Window
{
    private readonly AppConfig _config;
    private readonly GuardianService _guardian;
    private readonly Action<int, string> _onTriggerPanic;
    private readonly Action? _onOpenMirror;
    private readonly Action<bool>? _onToggleSkinBlur;
    private bool _isLoading = true;
    public bool AllowFullExit { get; set; } = false;

    public MainWindow(
        AppConfig config,
        GuardianService guardian,
        Action<int, string> onTriggerPanic,
        Action? onOpenMirror = null,
        Action<bool>? onToggleSkinBlur = null,
        string? phoneUrl = null)
    {
        InitializeComponent();
        _config = config;
        _guardian = guardian;
        _onTriggerPanic = onTriggerPanic;
        _onOpenMirror = onOpenMirror;
        _onToggleSkinBlur = onToggleSkinBlur;

        try
        {
            var shieldImg = IconGenerator.CreateAllianceShieldImageSource();
            DashboardShieldLogo.Source = shieldImg;
            Icon = shieldImg;
        }
        catch { }

        if (!string.IsNullOrEmpty(phoneUrl))
        {
            PhoneUrlTextBox.Text = phoneUrl;
            try
            {
                PhoneQrCodeImage.Source = MobileSyncServer.GenerateQrCodeBitmap(phoneUrl);
            }
            catch { }
        }

        LoadUiFromConfig();
        _isLoading = false;
    }

    private void OpenMirrorBtn_Click(object sender, RoutedEventArgs e)
    {
        _onOpenMirror?.Invoke();
    }

    public void LoadUiFromConfig()
    {
        _isLoading = true;

        TimeSpan streak = DateTime.UtcNow - _config.StreakStartUtc;
        if (streak.TotalSeconds < 0) streak = TimeSpan.Zero;
        DashboardStreakText.Text = $"{(int)streak.TotalDays}d {streak.Hours}h {streak.Minutes}m";
        DashboardUrgesText.Text = _config.UrgesDefeatedCount.ToString();

        UserNameInput.Text = _config.UserName;
        IdentityStatementInput.Text = _config.IdentityStatement;
        WhyReasonsInput.Text = string.Join(Environment.NewLine, _config.WhyIStartedReasons);
        AffirmationsInput.Text = string.Join(Environment.NewLine, _config.Affirmations);

        EnforceBrowserPolicyCheck.IsChecked = _config.EnforceBrowserGuestIncognitoDisable;
        KillBrowserOnTriggerCheck.IsChecked = _config.KillOffendingBrowserOnTrigger;
        AutoStartCheck.IsChecked = _config.AutoStartOnBoot;
        LiveSkinBlurCheck.IsChecked = _config.EnableLiveSkinImageBlur;
        PausePhoneAutoDetectCheck.IsChecked = _config.PhonePauseProtection;
        UpdateAiBlurButtonUi();

        RefreshKeywordsAndEvents();
        _isLoading = false;
    }

    private void UpdateAiBlurButtonUi()
    {
        if (_config.EnableLiveSkinImageBlur)
        {
            var greenBrush = new System.Windows.Media.SolidColorBrush(
                (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#059669"));
            AiBlurToggleBtn.Content = "🌫 AI Blur: ON";
            AiBlurToggleBtn.Background = greenBrush;
            AiBlurToggleBtn.Foreground = System.Windows.Media.Brushes.White;

            if (PhoneMockupTopBlurBtn != null)
            {
                PhoneMockupTopBlurBtn.Content = "🌫 Blur: ON";
                PhoneMockupTopBlurBtn.Background = greenBrush;
            }
            if (PhoneMockupMainBlurBtn != null)
            {
                PhoneMockupMainBlurBtn.Content = "🌫 AI Blur Shield: ACTIVE (Tap to Turn OFF)";
                PhoneMockupMainBlurBtn.Background = greenBrush;
            }
        }
        else
        {
            var offBrush = new System.Windows.Media.SolidColorBrush(
                (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#334155"));
            AiBlurToggleBtn.Content = "🌫 AI Blur: OFF";
            AiBlurToggleBtn.Background = offBrush;
            AiBlurToggleBtn.Foreground = System.Windows.Media.Brushes.LightGray;

            if (PhoneMockupTopBlurBtn != null)
            {
                PhoneMockupTopBlurBtn.Content = "🚫 Blur: OFF";
                PhoneMockupTopBlurBtn.Background = offBrush;
            }
            if (PhoneMockupMainBlurBtn != null)
            {
                PhoneMockupMainBlurBtn.Content = "🚫 AI Blur Shield: TURNED OFF (Tap to Turn ON)";
                PhoneMockupMainBlurBtn.Background = offBrush;
            }
        }
    }

    private void TurnOffBlurBtn_Click(object sender, RoutedEventArgs e)
    {
        SetBlurStateFromUi(false);
    }

    private void TurnOnBlurBtn_Click(object sender, RoutedEventArgs e)
    {
        SetBlurStateFromUi(true);
    }

    private void SetBlurStateFromUi(bool enabled)
    {
        _config.EnableLiveSkinImageBlur = enabled;
        _isLoading = true;
        LiveSkinBlurCheck.IsChecked = enabled;
        _isLoading = false;
        _config.Save();
        _config.PublishPhoneSyncToCloud();
        UpdateAiBlurButtonUi();
        _onToggleSkinBlur?.Invoke(enabled);
    }

    private void ShowApkInExplorer_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            System.Diagnostics.Process.Start("explorer.exe", "/select,\"C:\\Users\\Lenovo\\Desktop\\AllianceShield.apk\"");
        }
        catch { }
    }

    private void AiBlurToggleBtn_Click(object sender, RoutedEventArgs e)
    {
        _config.EnableLiveSkinImageBlur = !_config.EnableLiveSkinImageBlur;
        _isLoading = true;
        LiveSkinBlurCheck.IsChecked = _config.EnableLiveSkinImageBlur;
        _isLoading = false;
        _config.Save();
        UpdateAiBlurButtonUi();
        _onToggleSkinBlur?.Invoke(_config.EnableLiveSkinImageBlur);
    }

    public void RefreshKeywordsAndEvents()
    {
        CustomKeywordsListBox.ItemsSource = null;
        CustomKeywordsListBox.ItemsSource = _config.CustomKeywords.Count > 0
            ? _config.CustomKeywords.Select(k => k.Length >= 3 ? $"{k[0]}***{k[^1]} (Active — Hidden for Safety)" : "***").ToList()
            : new[] { "(Built-in 46+ adult & incognito/guest triggers active. Add any custom trigger words above.)" };

        RecentEventsListBox.ItemsSource = null;
        var recent = _config.History
            .OrderByDescending(h => h.Timestamp)
            .Take(25)
            .Select(h => $"[{h.Timestamp:MMM dd HH:mm}] Browser Protection Triggered ({h.DurationMinutes}m)")
            .ToList();

        RecentEventsListBox.ItemsSource = recent.Count > 0
            ? recent
            : new[] { "No lock triggers yet. Stay focused and strong!" };
    }

    private void SaveSettings_Click(object sender, RoutedEventArgs e)
    {
        _config.UserName = UserNameInput.Text.Trim();
        _config.IdentityStatement = IdentityStatementInput.Text.Trim();

        var whyLines = WhyReasonsInput.Text
            .Split(new[] { "\r\n", "\n" }, StringSplitOptions.RemoveEmptyEntries)
            .Select(s => s.Trim())
            .Where(s => s.Length > 0)
            .ToList();
        if (whyLines.Count > 0)
            _config.WhyIStartedReasons = whyLines;

        var affLines = AffirmationsInput.Text
            .Split(new[] { "\r\n", "\n" }, StringSplitOptions.RemoveEmptyEntries)
            .Select(s => s.Trim())
            .Where(s => s.Length > 0)
            .ToList();
        if (affLines.Count > 0)
            _config.Affirmations = affLines;

        _config.Save();
        _config.PublishPhoneSyncToCloud();
        _guardian.ApplyRegistryPolicies();

        SaveStatusText.Text = "✓ Saved & Synced to Phone!";
    }

    private void PolicyCheckbox_Changed(object sender, RoutedEventArgs e)
    {
        if (_isLoading) return;
        _config.EnforceBrowserGuestIncognitoDisable = EnforceBrowserPolicyCheck.IsChecked == true;
        _config.KillOffendingBrowserOnTrigger = KillBrowserOnTriggerCheck.IsChecked == true;
        _config.AutoStartOnBoot = AutoStartCheck.IsChecked == true;
        _config.EnableLiveSkinImageBlur = LiveSkinBlurCheck.IsChecked == true;
        _config.Save();
        UpdateAiBlurButtonUi();
        _guardian.ApplyRegistryPolicies();
        _onToggleSkinBlur?.Invoke(_config.EnableLiveSkinImageBlur);
    }

    private void PhoneControlCheckbox_Changed(object sender, RoutedEventArgs e)
    {
        if (_isLoading) return;
        _config.PhonePauseProtection = PausePhoneAutoDetectCheck.IsChecked == true;
        if (_config.PhonePauseProtection)
        {
            _config.PhoneUnlockToken = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        }
        _config.Save();
        _config.PublishPhoneSyncToCloud();
        PhoneRemoteStatusText.Text = _config.PhonePauseProtection
            ? "⏸ Auto-Detect Paused on Phone!"
            : "▶ Auto-Detect Active on Phone!";
    }

    private void RemoteUnlockPhone_Click(object sender, RoutedEventArgs e)
    {
        _config.PhoneUnlockToken = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        _config.Save();
        _config.PublishPhoneSyncToCloud();
        PhoneRemoteStatusText.Text = "✓ Unlock Signal Sent (Wi-Fi + 5G)!";
    }

    private void RemoteLockPhone15_Click(object sender, RoutedEventArgs e)
    {
        _config.PhoneRemoteLockToken = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        _config.PhoneRemoteLockMinutes = 15;
        _config.PhoneRemoteLockReason = "Remote 15m Lock from Laptop";
        _config.Save();
        _config.PublishPhoneSyncToCloud();
        PhoneRemoteStatusText.Text = "🔒 15m Lock Sent to Phone!";
    }

    private void AddKeyword_Click(object sender, RoutedEventArgs e)
    {
        string kw = NewKeywordInput.Text.Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(kw) || kw.Length < 3)
        {
            System.Windows.MessageBox.Show(
                "Please enter a keyword with at least 3 characters.",
                "Guardian Panic",
                MessageBoxButton.OK,
                MessageBoxImage.Information);
            return;
        }

        if (!_config.CustomKeywords.Contains(kw, StringComparer.OrdinalIgnoreCase))
        {
            _config.CustomKeywords.Add(kw);
            _config.Save();
            _config.PublishPhoneSyncToCloud();
            RefreshKeywordsAndEvents();
            PhoneRemoteStatusText.Text = $"✓ Added '{kw}' to Laptop & Phone!";
        }
        NewKeywordInput.Clear();
    }

    private void OpenPhonePreviewBtn_Click(object sender, RoutedEventArgs e)
    {
        OpenUrlInBrowser("http://localhost:7788/");
    }

    private void OpenBecomingBtn_Click(object sender, RoutedEventArgs e)
    {
        OpenUrlInBrowser("http://localhost:7788/becoming");
    }

    private static void OpenUrlInBrowser(string url)
    {
        try
        {
            string[] browsers = new[]
            {
                @"C:\Program Files\Google\Chrome\Application\chrome.exe",
                @"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
                @"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
                @"C:\Program Files\Microsoft\Edge\Application\msedge.exe"
            };
            foreach (var b in browsers)
            {
                if (System.IO.File.Exists(b))
                {
                    System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                    {
                        FileName = b,
                        Arguments = url,
                        UseShellExecute = false
                    });
                    return;
                }
            }
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
            {
                FileName = url,
                UseShellExecute = true
            });
        }
        catch { }
    }

    private void Trigger5Min_Click(object sender, RoutedEventArgs e)
    {
        _onTriggerPanic(5, "Manual 5-Minute Panic Button Activated");
    }

    private void Trigger15Min_Click(object sender, RoutedEventArgs e)
    {
        _onTriggerPanic(15, "Manual 15-Minute Panic Button Activated");
    }

    private void Trigger30Min_Click(object sender, RoutedEventArgs e)
    {
        _onTriggerPanic(30, "Manual 30-Minute Panic Button Activated");
    }

    private void Window_Closing(object sender, System.ComponentModel.CancelEventArgs e)
    {
        if (!AllowFullExit)
        {
            // Hide to System Tray instead of quitting so Guardian stays always active
            e.Cancel = true;
            Hide();
        }
    }
}
