using System;
using System.Collections.Generic;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using OpenCvSharp;
using OpenCvSharp.WpfExtensions;

namespace GuardianPanic;

public partial class AffirmationMirrorWindow : System.Windows.Window
{
    private readonly AppConfig _config;
    private readonly List<string> _statements = new();
    private int _currentIndex = 0;
    private int _spokenCount = 0;
    private CancellationTokenSource? _cts;

    public AffirmationMirrorWindow(AppConfig config)
    {
        InitializeComponent();
        _config = config;
        Icon = System.Windows.Interop.Imaging.CreateBitmapSourceFromHIcon(
            IconGenerator.CreateAllianceShieldIcon().Handle,
            Int32Rect.Empty,
            System.Windows.Media.Imaging.BitmapSizeOptions.FromEmptyOptions());

        if (!string.IsNullOrWhiteSpace(_config.IdentityStatement))
            _statements.Add(_config.IdentityStatement);

        _statements.AddRange(_config.Affirmations);
        _statements.AddRange(_config.WhyIStartedReasons);

        if (_statements.Count == 0)
        {
            _statements.Add("I am in full command of my mind, my energy, and my future.");
        }

        UpdateDisplay();
        StartCamera();
    }

    private void UpdateDisplay()
    {
        string text = _statements[_currentIndex % _statements.Count];
        CurrentAffirmationText.Text = $"\"{text}\"";
        SpokenCountText.Text = $"Affirmations Spoken: {_spokenCount} / {_statements.Count}";
    }

    private void StartCamera()
    {
        _cts = new CancellationTokenSource();
        var token = _cts.Token;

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
                        MirrorStatusText.Text = "No webcam found or camera in use. Speak the words below with full conviction!";
                    });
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
                        Cv2.Flip(frame, flipped, FlipMode.Y);
                        Dispatcher.Invoke(() =>
                        {
                            if (token.IsCancellationRequested) return;
                            MirrorPlaceholder.Visibility = Visibility.Collapsed;
                            MirrorCameraImage.Source = flipped.ToWriteableBitmap();
                        });
                    }
                    Thread.Sleep(35);
                }
            }
            catch
            {
                // Ignore camera stop errors
            }
            finally
            {
                try { capture?.Release(); capture?.Dispose(); } catch { }
            }
        }, token);
    }

    private void SpeakNext_Click(object sender, RoutedEventArgs e)
    {
        _spokenCount++;
        _currentIndex = (_currentIndex + 1) % _statements.Count;
        UpdateDisplay();
    }

    private void Close_Click(object sender, RoutedEventArgs e)
    {
        Close();
    }

    private void Window_Closing(object sender, System.ComponentModel.CancelEventArgs e)
    {
        try
        {
            _cts?.Cancel();
            _cts?.Dispose();
            _cts = null;
        }
        catch { }
    }
}
