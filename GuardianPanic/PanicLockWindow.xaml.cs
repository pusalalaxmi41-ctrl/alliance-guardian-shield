using System;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Input;
using System.Windows.Threading;
using OpenCvSharp;
using OpenCvSharp.WpfExtensions;

namespace GuardianPanic;

public partial class PanicLockWindow : System.Windows.Window
{
    private readonly AppConfig _config;
    private readonly bool _isPrimaryMonitor;
    private readonly Action<int>? _onExtendMinutes;
    private bool _allowClose = false;
    private int _affirmationIndex = 0;
    private int _challengeIndex = 0;
    private int _breathStep = 0;
    private readonly DispatcherTimer _breathTimer;

    private CancellationTokenSource? _cameraCts;
    private bool _isCameraRunning = false;

    public PanicLockWindow(
        AppConfig config,
        string triggerReason,
        bool isPrimaryMonitor,
        System.Windows.Rect bounds,
        Action<int>? onExtendMinutes = null)
    {
        InitializeComponent();
        _config = config;
        _isPrimaryMonitor = isPrimaryMonitor;
        _onExtendMinutes = onExtendMinutes;

        Left = bounds.Left;
        Top = bounds.Top;
        Width = bounds.Width;
        Height = bounds.Height;

        if (!_isPrimaryMonitor)
        {
            PrimaryScreenPanel.Visibility = Visibility.Collapsed;
            SecondaryScreenPanel.Visibility = Visibility.Visible;
        }
        else
        {
            PrimaryScreenPanel.Visibility = Visibility.Visible;
            SecondaryScreenPanel.Visibility = Visibility.Collapsed;
            StartCameraMirror();
        }

        PopulateContent(triggerReason);

        _breathTimer = new DispatcherTimer
        {
            Interval = TimeSpan.FromSeconds(1)
        };
        _breathTimer.Tick += BreathTimer_Tick;
        _breathTimer.Start();
    }

    private void PopulateContent(string triggerReason)
    {
        TriggerReasonBadge.Text = string.IsNullOrWhiteSpace(triggerReason)
            ? "GUARDIAN SHIELD ENGAGED — SYSTEM LOCKED"
            : $"GUARDIAN SHIELD ENGAGED — {triggerReason.ToUpperInvariant()}";

        TimeSpan streak = DateTime.UtcNow - _config.StreakStartUtc;
        if (streak.TotalSeconds < 0) streak = TimeSpan.Zero;
        StreakCounterText.Text = $"Clean Streak: {(int)streak.TotalDays}d {streak.Hours}h {streak.Minutes}m";
        UrgesDefeatedText.Text = $"Urges Defeated: {_config.UrgesDefeatedCount}";

        string name = string.IsNullOrWhiteSpace(_config.UserName) ? "CHAMPION" : _config.UserName.ToUpperInvariant();
        IdentityHeaderText.Text = $"REMEMBER WHO YOU ARE, {name}";
        IdentityStatementText.Text = _config.IdentityStatement;

        WhyReasonsItemsControl.ItemsSource = _config.WhyIStartedReasons;

        var rand = new Random();
        if (_config.Affirmations.Count > 0)
        {
            _affirmationIndex = rand.Next(_config.Affirmations.Count);
            UpdateAffirmationTexts(_config.Affirmations[_affirmationIndex]);
        }

        if (_config.ActionChallenges.Count > 0)
        {
            _challengeIndex = rand.Next(_config.ActionChallenges.Count);
            ActionChallengeText.Text = _config.ActionChallenges[_challengeIndex];
        }
    }

    private void UpdateAffirmationTexts(string text)
    {
        AffirmationText.Text = text;
        SecondaryAffirmationText.Text = text;
        MirrorAffirmationOverlayText.Text = $"\"{text}\"";
    }

    private void StartCameraMirror()
    {
        if (_isCameraRunning) return;
        _isCameraRunning = true;
        _cameraCts = new CancellationTokenSource();
        var token = _cameraCts.Token;

        CameraPlaceholderPanel.Visibility = Visibility.Visible;
        CameraStatusText.Text = "Starting Live Mirror Camera... Look Yourself in the Eyes.";

        Task.Run(() =>
        {
            VideoCapture? capture = null;
            try
            {
                capture = new VideoCapture(0, VideoCaptureAPIs.DSHOW);
                if (!capture.IsOpened())
                {
                    capture.Dispose();
                    capture = new VideoCapture(0);
                }

                if (!capture.IsOpened())
                {
                    Dispatcher.Invoke(() =>
                    {
                        CameraStatusText.Text = "No webcam detected or camera is in use. Focus on your affirmation below.";
                    });
                    _isCameraRunning = false;
                    return;
                }

                capture.FrameWidth = 640;
                capture.FrameHeight = 360;

                using var frame = new Mat();
                using var flipped = new Mat();

                while (!token.IsCancellationRequested)
                {
                    if (capture.Read(frame) && !frame.Empty())
                    {
                        // Mirror horizontally so it acts like a true mirror
                        Cv2.Flip(frame, flipped, FlipMode.Y);
                        Dispatcher.Invoke(() =>
                        {
                            if (token.IsCancellationRequested) return;
                            CameraPlaceholderPanel.Visibility = Visibility.Collapsed;
                            CameraFeedImage.Source = flipped.ToWriteableBitmap();
                        });
                    }
                    Thread.Sleep(35);
                }
            }
            catch
            {
                Dispatcher.Invoke(() =>
                {
                    CameraStatusText.Text = "Camera paused. Keep repeating your affirmation out loud.";
                    CameraPlaceholderPanel.Visibility = Visibility.Visible;
                });
            }
            finally
            {
                try { capture?.Release(); capture?.Dispose(); } catch { }
            }
        }, token);
    }

    private void StopCameraMirror()
    {
        _isCameraRunning = false;
        try
        {
            _cameraCts?.Cancel();
            _cameraCts?.Dispose();
            _cameraCts = null;
        }
        catch { }
    }

    private void ToggleCameraBtn_Click(object sender, RoutedEventArgs e)
    {
        if (_isCameraRunning)
        {
            StopCameraMirror();
            CameraFeedImage.Source = null;
            CameraPlaceholderPanel.Visibility = Visibility.Visible;
            CameraStatusText.Text = "Camera Mirror Paused. Click 'Camera On/Off' to see yourself.";
        }
        else
        {
            StartCameraMirror();
        }
    }

    public void UpdateCountdown(TimeSpan remaining, int totalSeconds)
    {
        if (remaining.TotalSeconds < 0)
            remaining = TimeSpan.Zero;

        string formatted = remaining.TotalHours >= 1
            ? $"{(int)remaining.TotalHours:D2}:{remaining.Minutes:D2}:{remaining.Seconds:D2}"
            : $"{remaining.Minutes:D2}:{remaining.Seconds:D2}";

        CountdownTimerText.Text = formatted;
        SecondaryTimerText.Text = formatted;

        if (totalSeconds > 0)
        {
            double elapsed = totalSeconds - remaining.TotalSeconds;
            double pct = Math.Clamp((elapsed / totalSeconds) * 100.0, 0, 100);
            LockProgressBar.Value = pct;
        }
    }

    private void BreathTimer_Tick(object? sender, EventArgs e)
    {
        _breathStep = (_breathStep + 1) % 16;
        int phase = _breathStep / 4;
        int secLeft = 4 - (_breathStep % 4);

        switch (phase)
        {
            case 0:
                BreathingPhaseText.Text = $"🫁 Box Breath: Inhale Slowly Through Nose... ({secLeft}s)";
                break;
            case 1:
                BreathingPhaseText.Text = $"🫁 Box Breath: Hold Gently... ({secLeft}s)";
                break;
            case 2:
                BreathingPhaseText.Text = $"🫁 Box Breath: Exhale Completely... ({secLeft}s)";
                break;
            case 3:
                BreathingPhaseText.Text = $"🫁 Box Breath: Rest & Stay Grounded... ({secLeft}s)";
                break;
        }
    }

    private void NextAffirmationButton_Click(object sender, RoutedEventArgs e)
    {
        if (_config.Affirmations.Count == 0) return;
        _affirmationIndex = (_affirmationIndex + 1) % _config.Affirmations.Count;
        UpdateAffirmationTexts(_config.Affirmations[_affirmationIndex]);
    }

    private void NextChallengeButton_Click(object sender, RoutedEventArgs e)
    {
        if (_config.ActionChallenges.Count == 0) return;
        _challengeIndex = (_challengeIndex + 1) % _config.ActionChallenges.Count;
        ActionChallengeText.Text = _config.ActionChallenges[_challengeIndex];
    }

    private void Add5Min_Click(object sender, RoutedEventArgs e)
    {
        _onExtendMinutes?.Invoke(5);
    }

    private void Add15Min_Click(object sender, RoutedEventArgs e)
    {
        _onExtendMinutes?.Invoke(15);
    }

    public void ForceUnlockAndClose()
    {
        _allowClose = true;
        _breathTimer.Stop();
        StopCameraMirror();
        Close();
    }

    private void Window_Closing(object sender, System.ComponentModel.CancelEventArgs e)
    {
        if (!_allowClose)
        {
            e.Cancel = true;
        }
        else
        {
            StopCameraMirror();
        }
    }

    private void Window_Deactivated(object sender, EventArgs e)
    {
        if (!_allowClose)
        {
            Topmost = true;
            Activate();
            Focus();
        }
    }

    private void Window_PreviewKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == Key.System || e.Key == Key.Escape || e.Key == Key.LWin || e.Key == Key.RWin)
        {
            e.Handled = true;
        }
    }
}
