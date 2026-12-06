using System;
using System.Windows;
using System.Windows.Input;
using System.Windows.Threading;

namespace GuardianPanic;

public partial class FloatingPanicWidget : Window
{
    private readonly AppConfig _config;
    private readonly Action<int, string> _onTriggerPanic;
    private readonly Action _onOpenDashboard;
    private readonly Action _onOpenMirror;

    private readonly DispatcherTimer _petAnimTimer;
    private readonly DispatcherTimer _quoteTimer;
    private bool _isDragging = false;
    private System.Windows.Point _mouseDownScreenPos;
    private int _tickCount = 0;
    private int _quoteIndex = 0;

    private static readonly string[] DefaultPetQuotes = new[]
    {
        "🛡 Stay sharp, Champion! Your focus is undefeated today.",
        "⚡ Feeling an urge? Tap me right now—let's lock in!",
        "👑 Remember who you are. Discipline = Freedom.",
        "🔥 Every hour clean rewires your brain for greatness.",
        "💧 Stand tall, take a deep breath, and keep building your future.",
        "📷 Tap me anytime to open your Mirror & speak your affirmations!"
    };

    public FloatingPanicWidget(
        AppConfig config,
        Action<int, string> onTriggerPanic,
        Action onOpenDashboard,
        Action onOpenMirror)
    {
        InitializeComponent();
        _config = config;
        _onTriggerPanic = onTriggerPanic;
        _onOpenDashboard = onOpenDashboard;
        _onOpenMirror = onOpenMirror;

        var workArea = SystemParameters.WorkArea;
        Left = workArea.Right - Width - 16;
        Top = workArea.Bottom - Height - 16;

        // Pet breathing & eye-blinking animation timer
        _petAnimTimer = new DispatcherTimer
        {
            Interval = TimeSpan.FromMilliseconds(180)
        };
        _petAnimTimer.Tick += PetAnimTimer_Tick;
        _petAnimTimer.Start();

        // Pet motivational speech bubble rotation timer
        _quoteTimer = new DispatcherTimer
        {
            Interval = TimeSpan.FromSeconds(14)
        };
        _quoteTimer.Tick += QuoteTimer_Tick;
        _quoteTimer.Start();
    }

    private void PetAnimTimer_Tick(object? sender, EventArgs e)
    {
        _tickCount++;

        // Gentle breathing pulse on outer shield ring
        double phase = Math.Sin(_tickCount * 0.35);
        PulseRing.Opacity = 0.45 + (phase + 1) * 0.25;

        // Blink pet eyes briefly every ~22 ticks (~4 seconds)
        bool isBlinking = (_tickCount % 22 == 0);
        LeftPetEye.Height = isBlinking ? 1.5 : 7.5;
        RightPetEye.Height = isBlinking ? 1.5 : 7.5;
    }

    private void QuoteTimer_Tick(object? sender, EventArgs e)
    {
        _quoteIndex++;
        TimeSpan streak = DateTime.UtcNow - _config.StreakStartUtc;
        if (_quoteIndex % 3 == 0 && _config.Affirmations.Count > 0)
        {
            var aff = _config.Affirmations[_quoteIndex % _config.Affirmations.Count];
            PetQuoteText.Text = $"🛡 {aff}";
        }
        else if (_quoteIndex % 4 == 0)
        {
            PetQuoteText.Text = $"🔥 Clean Streak: {(int)streak.TotalDays}d {streak.Hours}h | Urges Defeated: {_config.UrgesDefeatedCount}";
        }
        else
        {
            PetQuoteText.Text = DefaultPetQuotes[_quoteIndex % DefaultPetQuotes.Length];
        }
    }

    private void PetOrb_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        _isDragging = false;
        _mouseDownScreenPos = PointToScreen(e.GetPosition(this));
        ((UIElement)sender).CaptureMouse();
    }

    private void PetOrb_MouseMove(object sender, System.Windows.Input.MouseEventArgs e)
    {
        if (e.LeftButton == MouseButtonState.Pressed && ((UIElement)sender).IsMouseCaptured)
        {
            var currentScreenPos = PointToScreen(e.GetPosition(this));
            var delta = currentScreenPos - _mouseDownScreenPos;
            if (Math.Abs(delta.X) > 5 || Math.Abs(delta.Y) > 5)
            {
                _isDragging = true;
                Left += delta.X;
                Top += delta.Y;
                _mouseDownScreenPos = currentScreenPos;
            }
        }
    }

    private void PetOrb_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        ((UIElement)sender).ReleaseMouseCapture();
        if (!_isDragging)
        {
            // Pop open into the rectangular 5m / 15m / 30m chooser!
            ExpandToRectangle();
        }
        _isDragging = false;
    }

    public void ExpandToRectangle()
    {
        CircularPetView.Visibility = Visibility.Collapsed;
        ExpandedCommandView.Visibility = Visibility.Visible;
    }

    public void CollapseToCircle()
    {
        ExpandedCommandView.Visibility = Visibility.Collapsed;
        CircularPetView.Visibility = Visibility.Visible;
    }

    private void CollapseToCircle_Click(object sender, RoutedEventArgs e)
    {
        CollapseToCircle();
    }

    private void HidePetCompletely_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        _config.HideFloatingPetWidget = true;
        _config.Save();
        CollapseToCircle();
        Hide();
    }

    private void ExpandedBar_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState == MouseButtonState.Pressed)
        {
            DragMove();
        }
    }

    private void Panic5m_Click(object sender, RoutedEventArgs e)
    {
        CollapseToCircle();
        _onTriggerPanic(5, "Manual 5-Minute Shield Pet Lock");
    }

    private void Panic15m_Click(object sender, RoutedEventArgs e)
    {
        CollapseToCircle();
        _onTriggerPanic(15, "Manual 15-Minute Shield Pet Lock");
    }

    private void Panic30m_Click(object sender, RoutedEventArgs e)
    {
        CollapseToCircle();
        _onTriggerPanic(30, "Manual 30-Minute Shield Pet Lock");
    }

    private void OpenMirror_Click(object sender, RoutedEventArgs e)
    {
        CollapseToCircle();
        _onOpenMirror();
    }

    private void OpenDashboard_Click(object sender, RoutedEventArgs e)
    {
        CollapseToCircle();
        _onOpenDashboard();
    }
}
