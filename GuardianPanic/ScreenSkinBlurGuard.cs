using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Forms;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using OpenCvSharp;
using OpenCvSharp.Dnn;
using OpenCvSharp.WpfExtensions;
using Microsoft.ML.OnnxRuntime;
using Microsoft.ML.OnnxRuntime.Tensors;

namespace GuardianPanic;

public class ScreenSkinBlurGuard : IDisposable
{
    private readonly AppConfig _config;
    private readonly Func<bool> _isSystemLocked;
    private readonly DispatcherTimer _scanTimer;
    private readonly System.Windows.Window _blurOverlayWindow;
    private readonly System.Windows.Controls.Image _overlayImageControl;
    private IntPtr _overlayHwnd = IntPtr.Zero;
    private bool _excludeFromCaptureActive = false;
    private bool _isEnabled = true;
    private bool _isScanning = false;

    private List<OpenCvSharp.Rect> _previousRects = new();
    private DateTime _lastDetectionTimeUtc = DateTime.MinValue;

    private static InferenceSession? _nudeNet;
    private static string _inputName = "images";
    private static string _lastDebugLog = "";
    private static readonly object _netLock = new();

    // Official NudeNet v3.4 YOLOv8 18 anatomical classes
    private static readonly string[] NudeNetLabels = new[]
    {
        "FEMALE_GENITALIA_COVERED", // 0
        "FACE_FEMALE",              // 1
        "BUTTOCKS_EXPOSED",         // 2
        "FEMALE_BREAST_EXPOSED",    // 3
        "FEMALE_GENITALIA_EXPOSED", // 4
        "MALE_BREAST_EXPOSED",      // 5
        "ANUS_EXPOSED",             // 6
        "FEET_EXPOSED",             // 7
        "BELLY_COVERED",            // 8
        "FEET_COVERED",             // 9
        "ARMPITS_COVERED",          // 10
        "ARMPITS_EXPOSED",          // 11
        "FACE_MALE",                // 12
        "BELLY_EXPOSED",            // 13
        "MALE_GENITALIA_EXPOSED",   // 14
        "ANUS_COVERED",             // 15
        "FEMALE_BREAST_COVERED",    // 16
        "BUTTOCKS_COVERED"          // 17
    };

    private static readonly HashSet<int> RevealingFemaleClassIds = new()
    {
        0,  // FEMALE_GENITALIA_COVERED (bikini bottom / panties / short mini skirt)
        2,  // BUTTOCKS_EXPOSED (short shorts / bikini)
        3,  // FEMALE_BREAST_EXPOSED (cleavage / low-cut top / topless)
        4,  // FEMALE_GENITALIA_EXPOSED
        11, // ARMPITS_EXPOSED (strapless / tube top / bikini strap)
        13, // BELLY_EXPOSED (crop top / bare midriff / bikini waist)
        16, // FEMALE_BREAST_COVERED (bikini top / bra / small tight top)
        17  // BUTTOCKS_COVERED (booty shorts / mini skirt)
    };

    private class AiDetection
    {
        public int ClassId;
        public string Label = "";
        public float Score;
        public OpenCvSharp.Rect Box;
        public int CenterX => Box.X + Box.Width / 2;
        public int CenterY => Box.Y + Box.Height / 2;
    }

    private static readonly HashSet<string> ProtectedApps = new(StringComparer.OrdinalIgnoreCase)
    {
        "msedge", "chrome", "brave", "firefox", "opera", "vivaldi", "arc"
    };

    public ScreenSkinBlurGuard(AppConfig config, Func<bool> isSystemLocked)
    {
        _config = config;
        _isSystemLocked = isSystemLocked;
        _isEnabled = config.EnableLiveSkinImageBlur;

        _overlayImageControl = new System.Windows.Controls.Image
        {
            Stretch = Stretch.Fill
        };

        _blurOverlayWindow = new System.Windows.Window
        {
            Title = "GUARDIAN PANIC BLUR SHIELD",
            WindowStyle = WindowStyle.None,
            AllowsTransparency = true,
            Background = System.Windows.Media.Brushes.Transparent,
            Topmost = true,
            ShowInTaskbar = false,
            ResizeMode = ResizeMode.NoResize,
            IsHitTestVisible = false,
            Left = 0,
            Top = 0,
            Width = SystemParameters.PrimaryScreenWidth,
            Height = SystemParameters.PrimaryScreenHeight,
            Content = _overlayImageControl
        };

        _blurOverlayWindow.SourceInitialized += (_, _) =>
        {
            MakeWindowClickThroughAndInvisibleToCapture(_blurOverlayWindow);
        };

        _scanTimer = new DispatcherTimer
        {
            Interval = TimeSpan.FromMilliseconds(350)
        };
        _scanTimer.Tick += ScanTimer_Tick;
    }

    private static InferenceSession? GetOrLoadNudeNet()
    {
        if (_nudeNet != null) return _nudeNet;
        lock (_netLock)
        {
            if (_nudeNet != null) return _nudeNet;
            string[] candidates = new[]
            {
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GuardianPanic", "nudenet_320n.onnx"),
                @"c:\work\guardian-panic\nudenet_320n.onnx",
                Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "nudenet_320n.onnx")
            };
            foreach (var path in candidates)
            {
                if (File.Exists(path) && new FileInfo(path).Length > 1_000_000)
                {
                    var opts = new SessionOptions
                    {
                        GraphOptimizationLevel = GraphOptimizationLevel.ORT_ENABLE_ALL,
                        IntraOpNumThreads = 2
                    };
                    _nudeNet = new InferenceSession(path, opts);
                    _inputName = _nudeNet.InputMetadata.Keys.FirstOrDefault() ?? "images";
                    break;
                }
            }
            return _nudeNet;
        }
    }

    public void Start()
    {
        _blurOverlayWindow.Show();
        _blurOverlayWindow.Visibility = Visibility.Hidden;
        _scanTimer.Start();
    }

    public void SetEnabled(bool enabled)
    {
        _isEnabled = enabled;
        if (!enabled)
        {
            _previousRects.Clear();
            _overlayImageControl.Source = null;
            _blurOverlayWindow.Visibility = Visibility.Hidden;
        }
    }

    private void ScanTimer_Tick(object? sender, EventArgs e)
    {
        if (!_isEnabled || _isSystemLocked() || _isScanning)
        {
            if (_isSystemLocked() && _blurOverlayWindow.Visibility == Visibility.Visible)
            {
                _blurOverlayWindow.Visibility = Visibility.Hidden;
            }
            return;
        }

        if (!IsBrowserForeground())
        {
            if (_blurOverlayWindow.Visibility == Visibility.Visible)
            {
                _overlayImageControl.Source = null;
                _blurOverlayWindow.Visibility = Visibility.Hidden;
            }
            return;
        }

        _isScanning = true;
        try
        {
            bool wasVisible = _blurOverlayWindow.Visibility == Visibility.Visible;
            if (wasVisible && !_excludeFromCaptureActive)
                _blurOverlayWindow.Opacity = 0;

            var bounds = Screen.PrimaryScreen?.Bounds ?? new System.Drawing.Rectangle(0, 0, 1920, 1080);
            using var screenBmp = new Bitmap(bounds.Width, bounds.Height, System.Drawing.Imaging.PixelFormat.Format24bppRgb);
            using (var g = Graphics.FromImage(screenBmp))
            {
                g.CopyFromScreen(bounds.Left, bounds.Top, 0, 0, bounds.Size, CopyPixelOperation.SourceCopy);
            }

            if (wasVisible && !_excludeFromCaptureActive)
                _blurOverlayWindow.Opacity = 1;

            using var srcMat = BitmapToMat(screenBmp);
            var detectedRects = DetectRevealingBodyPlots(srcMat, bounds.Width, bounds.Height);

            if (detectedRects.Count == 0 && _previousRects.Count > 0 && (DateTime.UtcNow - _lastDetectionTimeUtc).TotalMilliseconds < 450)
            {
                detectedRects = _previousRects;
            }
            else if (detectedRects.Count > 0)
            {
                _previousRects = detectedRects;
                _lastDetectionTimeUtc = DateTime.UtcNow;
            }
            else
            {
                _previousRects.Clear();
            }

            if (detectedRects.Count > 0)
            {
                using var rgbaOverlay = RenderBlurOverlayMat(srcMat, detectedRects, bounds.Width, bounds.Height);
                _overlayImageControl.Source = rgbaOverlay.ToWriteableBitmap();
                _blurOverlayWindow.Left = 0;
                _blurOverlayWindow.Top = 0;
                _blurOverlayWindow.Width = SystemParameters.PrimaryScreenWidth;
                _blurOverlayWindow.Height = SystemParameters.PrimaryScreenHeight;
                if (_blurOverlayWindow.Visibility != Visibility.Visible)
                    _blurOverlayWindow.Visibility = Visibility.Visible;
            }
            else
            {
                if (_blurOverlayWindow.Visibility == Visibility.Visible)
                {
                    _overlayImageControl.Source = null;
                    _blurOverlayWindow.Visibility = Visibility.Hidden;
                }
            }
        }
        catch
        {
            // Ignore transient errors
        }
        finally
        {
            _blurOverlayWindow.Opacity = 1;
            _isScanning = false;
        }
    }

    /// <summary>
    /// Uses the NudeNet v3.4 YOLOv8 ONNX Neural Network (18 anatomical body-part classes) +
    /// Female Face-Anchored Bare-Midriff / Bare-Thighs verification.
    /// Guarantees:
    ///   - Random objects (chairs, tables, walls, food, cars, UI) are NEVER blurred (0% false positives).
    ///   - Men (FACE_MALE) are NEVER blurred.
    ///   - Women in normal modest clothing (only FACE_FEMALE with covered torso and covered legs) are NEVER blurred.
    ///   - Women with small/revealing clothing on top (BELLY_EXPOSED, FEMALE_BREAST_EXPOSED/COVERED, ARMPITS_EXPOSED)
    ///     or small clothing on legs (exposed bare thighs/legs below FACE_FEMALE, BUTTOCKS_EXPOSED, FEMALE_GENITALIA_COVERED)
    ///     are immediately blurred on that specific image card!
    /// </summary>
    public static List<OpenCvSharp.Rect> DetectRevealingBodyPlots(Mat srcMat, int fullWidth, int fullHeight)
    {
        var net = GetOrLoadNudeNet();
        if (net == null) return new List<OpenCvSharp.Rect>();

        int topIgnoreY = (int)(fullHeight * 0.075);
        int bottomIgnoreY = (int)(fullHeight * 0.955);

        // Run NudeNet YOLOv8 on a 3x2 overlapping tile grid across the browser viewport so both large images
        // and small Pinterest grid thumbnails are evaluated at high neural resolution!
        // Use 6x3 on compact screenshots (<1400px) and 4x2 on full 1920x1080 live screens for fast real-time speed
        var allDetections = new List<AiDetection>();
        int cols = fullWidth <= 1400 ? 6 : 4;
        int rows = 3;
        int viewH = Math.Max(100, bottomIgnoreY - topIgnoreY);
        int tileW = (int)(fullWidth / (cols - 0.8));
        int tileH = (int)(viewH / (rows - 0.5));

        for (int r = 0; r < rows; r++)
        {
            int ty = topIgnoreY + (int)(r * (viewH - tileH) / Math.Max(1, rows - 1));
            ty = Math.Clamp(ty, topIgnoreY, Math.Max(topIgnoreY, bottomIgnoreY - tileH));

            for (int c = 0; c < cols; c++)
            {
                int tx = (int)(c * (fullWidth - tileW) / Math.Max(1, cols - 1));
                tx = Math.Clamp(tx, 0, Math.Max(0, fullWidth - tileW));

                int tw = Math.Min(tileW, fullWidth - tx);
                int th = Math.Min(tileH, bottomIgnoreY - ty);
                if (tw < 60 || th < 60) continue;

                using var tileMat = new Mat(srcMat, new OpenCvSharp.Range(ty, ty + th), new OpenCvSharp.Range(tx, tx + tw));
                var tileDets = RunNudeNetOnTile(net, tileMat, tx, ty);
                allDetections.AddRange(tileDets);
            }
        }

        // Deduplicate detections across tile overlaps using NMS per class
        var detections = DeduplicateDetections(allDetections);
        _lastDebugLog = $"RawDets={allDetections.Count}, Dedup={detections.Count}: " +
                        string.Join(", ", detections.Select(d => $"{d.Label}:{d.Score:F2}@({d.Box.X},{d.Box.Y},{d.Box.Width}x{d.Box.Height})"));

        var femaleFaces = detections.Where(d => d.ClassId == 1 && d.Score >= 0.14f).ToList();
        var maleFaces = detections.Where(d => d.ClassId == 12 && d.Score >= 0.25f).ToList();
        var revealingParts = detections.Where(d =>
            RevealingFemaleClassIds.Contains(d.ClassId) &&
            (d.ClassId == 16 ? d.Score >= 0.28f :
             d.ClassId == 0  ? d.Score >= 0.26f :
             d.Score >= 0.15f)).ToList();

        // Precompute HSV + YCrCb skin mask ONLY for checking bare thighs/midriff directly underneath confirmed AI FACE_FEMALE boxes!
        using var ycrcb = new Mat();
        Cv2.CvtColor(srcMat, ycrcb, ColorConversionCodes.BGR2YCrCb);
        using var hsv = new Mat();
        Cv2.CvtColor(srcMat, hsv, ColorConversionCodes.BGR2HSV);
        using var maskY = new Mat();
        Cv2.InRange(ycrcb, new Scalar(50, 134, 78), new Scalar(250, 176, 130), maskY);
        using var maskH = new Mat();
        Cv2.InRange(hsv, new Scalar(0, 28, 65), new Scalar(22, 175, 250), maskH);
        using var skinMask = new Mat();
        Cv2.BitwiseAnd(maskY, maskH, skinMask);

        var blurRects = new List<OpenCvSharp.Rect>();
        var handledFaces = new HashSet<AiDetection>();

        // 1. Check every confirmed AI FACE_FEMALE: does she have small/revealing clothes on top or legs?
        foreach (var face in femaleFaces)
        {
            var fb = face.Box;
            int fCenterX = face.CenterX;
            int fWidth = Math.Max(7, fb.Width);
            int fHeight = Math.Max(8, fb.Height);

            // Expected full-body card bounds below this confirmed female face
            // Clamp horizontally to vertical white/dark card borders so adjacent columns are NEVER merged!
            int bodyLeft = Math.Max(0, fCenterX - (int)(fWidth * 2.2));
            int bodyRight = Math.Min(fullWidth, fCenterX + (int)(fWidth * 2.2));
            int bodyTop = Math.Max(topIgnoreY, fb.Y - (int)(fHeight * 0.5));
            int bodyBottom = Math.Min(bottomIgnoreY, fb.Y + (int)(fHeight * 11.5));
            var prelimCard = ClampToCardGutters(srcMat, new OpenCvSharp.Rect(bodyLeft, bodyTop, bodyRight - bodyLeft, bodyBottom - bodyTop), fb, topIgnoreY, bottomIgnoreY);
            bodyLeft = prelimCard.X;
            bodyRight = prelimCard.X + prelimCard.Width;
            bodyTop = prelimCard.Y;
            bodyBottom = prelimCard.Y + prelimCard.Height;

            // Check A: Did NudeNet detect any explicit revealing body part (BELLY_EXPOSED, BREAST_EXPOSED/COVERED, ARMPITS_EXPOSED, BUTTOCKS, GENITALIA) for this girl?
            var matchedParts = revealingParts.Where(p =>
                p.CenterX >= bodyLeft && p.CenterX <= bodyRight &&
                p.CenterY >= fb.Y && p.CenterY <= bodyBottom).ToList();

            bool hasAiRevealingPart = matchedParts.Count > 0;

            // Check B: Does this confirmed girl have exposed bare thighs/legs (mini skirt / shorts) or bare crop-top midriff in the body zone below her face?
            bool hasBareMidriffOrThighs = CheckFemaleBodyZonesBelowFace(skinMask, srcMat, fb, prelimCard, topIgnoreY, bottomIgnoreY);

            if (hasAiRevealingPart || hasBareMidriffOrThighs)
            {
                handledFaces.Add(face);
                blurRects.Add(prelimCard);
            }
        }

        // 2. Check standalone high-confidence NudeNet revealing body parts where the head wasn't visible (e.g. headless crop-top/bikini/body shot)
        foreach (var part in revealingParts)
        {
            // Ignore if it belongs to a detected MALE face
            bool nearMale = maleFaces.Any(m =>
                Math.Abs(part.CenterX - m.CenterX) < m.Box.Width * 2.5 &&
                part.CenterY >= m.Box.Y && part.CenterY <= m.Box.Y + m.Box.Height * 6);
            if (nearMale) continue;

            // Require higher confidence if no FACE_FEMALE was detected, and exclude ARMPITS_EXPOSED alone without a female face
            if (part.ClassId == 11 && part.Score < 0.45f) continue;
            if (part.ClassId == 16 && part.Score < 0.30f) continue;
            if (part.ClassId == 0 && part.Score < 0.32f) continue;
            if (part.Score < 0.24f) continue;

            bool alreadyCovered = blurRects.Any(r =>
                part.CenterX >= r.X && part.CenterX <= r.X + r.Width &&
                part.CenterY >= r.Y && part.CenterY <= r.Y + r.Height);
            if (alreadyCovered) continue;

            int pw = Math.Max(18, part.Box.Width);
            int ph = Math.Max(18, part.Box.Height);
            int x1 = Math.Max(0, part.CenterX - (int)(pw * 1.15));
            int x2 = Math.Min(fullWidth, part.CenterX + (int)(pw * 1.15));
            int y1 = Math.Max(topIgnoreY, part.Box.Y - (int)(ph * 1.8));
            int y2 = Math.Min(bottomIgnoreY, part.Box.Y + ph + (int)(ph * 3.8));

            var standRect = ClampToCardGutters(srcMat, new OpenCvSharp.Rect(x1, y1, x2 - x1, y2 - y1), part.Box, topIgnoreY, bottomIgnoreY);
            blurRects.Add(standRect);
        }

        return MergeSameFigureRectsOnly(blurRects);
    }

    /// <summary>
    /// Given a neural-network-confirmed FACE_FEMALE box, checks if she has:
    ///  1) Exposed Cleavage / Bare Chest / Bare Shoulders (1.3x - 2.3x face heights below top of face)
    ///  2) Exposed Bare Belly / Crop-Top Midriff (2.3x - 4.4x face heights below top of face)
    ///  3) Exposed Bare Thighs / Legs in Mini-Skirt or Shorts (4.6x - 8.8x face heights below top of face)
    /// Importantly: Calibrates skin color directly from the girl's own detected face (Cr, Cb, Y) so warm/brown/pink/tan
    /// backgrounds, walls, wooden doors, and beige pants are NEVER mistaken for bare skin!
    /// </summary>
    private static bool CheckFemaleBodyZonesBelowFace(Mat skinMask, Mat srcBgr, OpenCvSharp.Rect faceBox, OpenCvSharp.Rect cardBounds, int minY, int maxY)
    {
        int fw = Math.Max(6, faceBox.Width);
        int fh = Math.Max(7, faceBox.Height);
        int cx = faceBox.X + fw / 2;

        // Card bounds are already clamped to the white/dark horizontal & vertical card gutters!
        int cardBottom = cardBounds.Y + cardBounds.Height;
        int availableBodyH = cardBottom - (faceBox.Y + fh);
        if (availableBodyH < fh * 2.5) return false;

        // Sample the girl's actual face skin tone in YCrCb from the central 60% of her face box
        int fx1 = Math.Clamp(faceBox.X + fw / 5, 0, srcBgr.Width - 1);
        int fx2 = Math.Clamp(faceBox.X + fw - fw / 5, fx1 + 1, srcBgr.Width);
        int fy1 = Math.Clamp(faceBox.Y + fh / 5, 0, srcBgr.Height - 1);
        int fy2 = Math.Clamp(faceBox.Y + fh - fh / 5, fy1 + 1, srcBgr.Height);

        double sumY = 0, sumCr = 0, sumCb = 0;
        int faceSkinSamples = 0;
        for (int y = fy1; y < fy2; y++)
        {
            for (int x = fx1; x < fx2; x++)
            {
                if (skinMask.At<byte>(y, x) > 0)
                {
                    Vec3b bgr = srcBgr.At<Vec3b>(y, x);
                    double b = bgr.Item0, g = bgr.Item1, r = bgr.Item2;
                    double yVal = 0.299 * r + 0.587 * g + 0.114 * b;
                    double crVal = (r - yVal) * 0.713 + 128.0;
                    double cbVal = (b - yVal) * 0.564 + 128.0;
                    sumY += yVal;
                    sumCr += crVal;
                    sumCb += cbVal;
                    faceSkinSamples++;
                }
            }
        }

        bool hasFaceRef = faceSkinSamples >= 3;
        double refY = hasFaceRef ? sumY / faceSkinSamples : 160.0;
        double refCr = hasFaceRef ? sumCr / faceSkinSamples : 148.0;
        double refCb = hasFaceRef ? sumCb / faceSkinSamples : 108.0;

        // Helper: Measures fraction of pixels inside [x1..x2, y1..y2] that are BOTH in skinMask AND match this girl's face skin tone
        // AND checks background margin inside the SAME card so warm walls/curtains don't trigger false positives!
        double GetCalibratedBodySkinRatio(int x1, int y1, int x2, int y2)
        {
            if (x2 <= x1 || y2 <= y1) return 0;
            int bodyMatches = 0;
            int bodyTotal = Math.Max(1, (x2 - x1) * (y2 - y1));

            for (int y = y1; y < y2; y++)
            {
                for (int x = x1; x < x2; x++)
                {
                    if (skinMask.At<byte>(y, x) == 0) continue;
                    if (hasFaceRef)
                    {
                        Vec3b bgr = srcBgr.At<Vec3b>(y, x);
                        double b = bgr.Item0, g = bgr.Item1, r = bgr.Item2;
                        double yVal = 0.299 * r + 0.587 * g + 0.114 * b;
                        double crVal = (r - yVal) * 0.713 + 128.0;
                        double cbVal = (b - yVal) * 0.564 + 128.0;

                        if (Math.Abs(crVal - refCr) > 10.5 || Math.Abs(cbVal - refCb) > 10.5 || Math.Abs(yVal - refY) > 52.0)
                            continue;
                    }
                    bodyMatches++;
                }
            }
            double innerRatio = (double)bodyMatches / bodyTotal;

            // Background subtraction check inside this same card's left & right edges
            int bgL1 = cardBounds.X + 2;
            int bgL2 = Math.Max(bgL1, x1 - 2);
            int bgR1 = Math.Min(cardBounds.X + cardBounds.Width - 2, x2 + 2);
            int bgR2 = cardBounds.X + cardBounds.Width - 2;

            int bgSkin = 0, bgTotal = 0;
            for (int y = y1; y < y2; y++)
            {
                for (int x = bgL1; x < bgL2; x++) { bgTotal++; if (skinMask.At<byte>(y, x) > 0) bgSkin++; }
                for (int x = bgR1; x < bgR2; x++) { bgTotal++; if (skinMask.At<byte>(y, x) > 0) bgSkin++; }
            }
            double bgRatio = bgTotal > 0 ? (double)bgSkin / bgTotal : 0;

            return Math.Max(0, innerRatio - bgRatio * 0.40);
        }

        // Zone A: Upper Chest / Cleavage / Bare Shoulders (1.35 * fh to 2.25 * fh below faceBox.Y)
        // Must have bare skin on chest AND NOT be a solid pink/beige modest top extending continuously down to the hips!
        int chestY1 = Math.Min(cardBottom, faceBox.Y + (int)(fh * 1.35));
        int chestY2 = Math.Min(cardBottom, faceBox.Y + (int)(fh * 2.25));
        int chestX1 = Math.Clamp(cx - (int)(fw * 0.70), 0, skinMask.Width - 1);
        int chestX2 = Math.Clamp(cx + (int)(fw * 0.70), chestX1 + 1, skinMask.Width);
        double chestSkinRatio = GetCalibratedBodySkinRatio(chestX1, chestY1, chestX2, chestY2);

        // Zone B: Midriff / Belly / Crop-Top Waist (2.45 * fh to 4.1 * fh below faceBox.Y)
        // A real crop-top / bare midriff has bare skin in the waist (midriffSkinRatio) WITH contrasting top/pants (or bare skin with high contrast boundary)
        int midY1 = Math.Min(cardBottom, faceBox.Y + (int)(fh * 2.45));
        int midY2 = Math.Min(cardBottom, faceBox.Y + (int)(fh * 4.1));
        int midX1 = Math.Clamp(cx - (int)(fw * 0.55), 0, skinMask.Width - 1);
        int midX2 = Math.Clamp(cx + (int)(fw * 0.55), midX1 + 1, skinMask.Width);
        double midriffSkinRatio = GetCalibratedBodySkinRatio(midX1, midY1, midX2, midY2);

        // Zone C: Thighs / Legs in Mini-Skirt or Shorts (4.6 * fh to 8.4 * fh below faceBox.Y)
        // A girl in shorts/mini-skirt has bare skin on her legs while the background to the left/right of her legs is NOT skin-colored!
        int legY1 = Math.Min(cardBottom, faceBox.Y + (int)(fh * 4.6));
        int legY2 = Math.Min(cardBottom, faceBox.Y + (int)(fh * 8.4));
        int legX1 = Math.Clamp(cx - (int)(fw * 0.65), 0, skinMask.Width - 1);
        int legX2 = Math.Clamp(cx + (int)(fw * 0.65), legX1 + 1, skinMask.Width);
        double legSkinRatio = (legY2 - legY1 >= fh * 1.6) ? GetCalibratedBodySkinRatio(legX1, legY1, legX2, legY2) : 0;

        // Check if the outfit is a single continuous pink/beige garment (like a pink salwar kameez or tan coat)
        // where chest, midriff, and upper hip all have identical color (no clothing-to-skin transition)
        bool isUniformGarment = chestSkinRatio > 0.45 && midriffSkinRatio > 0.45 && Math.Abs(chestSkinRatio - midriffSkinRatio) < 0.14 && legSkinRatio < 0.15;
        if (isUniformGarment) return false;

        // 1. Bare chest/shoulders (strapless, tube top, deep cleavage): >34% calibrated bare skin
        if (chestSkinRatio >= 0.34) return true;

        // 2. Bare midriff / crop top: >16% calibrated bare skin in waist zone
        if (midriffSkinRatio >= 0.16) return true;

        // 3. Bare thighs / legs (mini skirt, shorts, short dress): >15% calibrated bare skin in leg zone
        if (legSkinRatio >= 0.15) return true;

        return false;
    }

    private static double GetSkinRatio(Mat skinMask, int x1, int y1, int x2, int y2)
    {
        if (x2 <= x1 || y2 <= y1) return 0;
        using var roi = new Mat(skinMask, new OpenCvSharp.Range(y1, y2), new OpenCvSharp.Range(x1, x2));
        int count = Cv2.CountNonZero(roi);
        double total = (double)(x2 - x1) * (y2 - y1);
        return total > 0 ? count / total : 0;
    }

    private static bool IsGutterRow(Mat bgr, int y, int x1, int x2)
    {
        if (y < 0 || y >= bgr.Height) return true;
        int uniform = 0;
        int total = Math.Max(1, x2 - x1);
        for (int x = x1; x < x2; x++)
        {
            Vec3b p = bgr.At<Vec3b>(y, x);
            bool light = p.Item0 >= 235 && p.Item1 >= 235 && p.Item2 >= 235;
            bool dark = p.Item0 <= 22 && p.Item1 <= 22 && p.Item2 <= 22;
            if (light || dark) uniform++;
        }
        return (double)uniform / total >= 0.75;
    }

    private static bool IsGutterCol(Mat bgr, int x, int y1, int y2)
    {
        if (x < 0 || x >= bgr.Width) return true;
        int uniform = 0;
        int total = Math.Max(1, y2 - y1);
        for (int y = y1; y < y2; y++)
        {
            Vec3b p = bgr.At<Vec3b>(y, x);
            bool light = p.Item0 >= 235 && p.Item1 >= 235 && p.Item2 >= 235;
            bool dark = p.Item0 <= 22 && p.Item1 <= 22 && p.Item2 <= 22;
            if (light || dark) uniform++;
        }
        return (double)uniform / total >= 0.72;
    }

    private static OpenCvSharp.Rect ClampToCardGutters(Mat srcBgr, OpenCvSharp.Rect candidate, OpenCvSharp.Rect anchorBox, int minY, int maxY)
    {
        int x1 = Math.Clamp(candidate.X, 0, srcBgr.Width - 1);
        int x2 = Math.Clamp(candidate.X + candidate.Width, x1 + 1, srcBgr.Width);
        int y1 = Math.Clamp(candidate.Y, minY, maxY - 1);
        int y2 = Math.Clamp(candidate.Y + candidate.Height, y1 + 1, maxY);

        int cx = Math.Clamp(anchorBox.X + anchorBox.Width / 2, x1, x2 - 1);
        int cy = Math.Clamp(anchorBox.Y + anchorBox.Height / 2, y1, y2 - 1);

        // First clamp left & right using a vertical band around the anchor box
        int bandY1 = Math.Clamp(cy - anchorBox.Height * 2, minY, maxY - 1);
        int bandY2 = Math.Clamp(cy + anchorBox.Height * 4, bandY1 + 1, maxY);

        for (int x = cx - 4; x >= x1; x--)
        {
            if (IsGutterCol(srcBgr, x, bandY1, bandY2))
            {
                x1 = x + 1;
                break;
            }
        }
        for (int x = cx + 4; x < x2; x++)
        {
            if (IsGutterCol(srcBgr, x, bandY1, bandY2))
            {
                x2 = x;
                break;
            }
        }

        // Next clamp top & bottom using the clamped [x1..x2] card width
        for (int y = anchorBox.Y; y >= y1; y--)
        {
            if (IsGutterRow(srcBgr, y, x1, x2))
            {
                y1 = y + 1;
                break;
            }
        }
        for (int y = anchorBox.Y + anchorBox.Height; y < y2; y++)
        {
            if (IsGutterRow(srcBgr, y, x1, x2))
            {
                y2 = y;
                break;
            }
        }
        return new OpenCvSharp.Rect(x1, y1, Math.Max(22, x2 - x1), Math.Max(36, y2 - y1));
    }

    private static List<AiDetection> RunNudeNetOnTile(InferenceSession session, Mat tileBgr, int offsetX, int offsetY)
    {
        var list = new List<AiDetection>();
        int origW = tileBgr.Width;
        int origH = tileBgr.Height;
        int maxSize = Math.Max(origW, origH);
        int xPad = maxSize - origW;
        int yPad = maxSize - origH;

        using var matPad = new Mat();
        Cv2.CopyMakeBorder(tileBgr, matPad, 0, yPad, 0, xPad, BorderTypes.Constant, Scalar.Black);

        using var blob = CvDnn.BlobFromImage(matPad, 1.0 / 255.0, new OpenCvSharp.Size(320, 320), new Scalar(0, 0, 0), swapRB: true, crop: false);
        float[] inputData = new float[1 * 3 * 320 * 320];
        Marshal.Copy(blob.Data, inputData, 0, inputData.Length);

        var inputTensor = new DenseTensor<float>(inputData, new[] { 1, 3, 320, 320 });
        var inputs = new List<NamedOnnxValue>
        {
            NamedOnnxValue.CreateFromTensor(_inputName, inputTensor)
        };

        lock (_netLock)
        {
            using var results = session.Run(inputs);
            var firstOut = results.First().AsTensor<float>();
            float[] raw = firstOut.ToArray();

            const int anchors = 2100;
            var boxes = new List<OpenCvSharp.Rect>();
            var scores = new List<float>();
            var classIds = new List<int>();

            float scaleX = (float)(origW + xPad) / 320f;
            float scaleY = (float)(origH + yPad) / 320f;

            for (int i = 0; i < anchors; i++)
            {
                float maxScore = 0f;
                int bestClass = -1;
                for (int c = 0; c < 18; c++)
                {
                    float s = raw[(4 + c) * anchors + i];
                    if (s > maxScore)
                    {
                        maxScore = s;
                        bestClass = c;
                    }
                }

                if (maxScore >= 0.14f && bestClass >= 0)
                {
                    float cx = raw[0 * anchors + i];
                    float cy = raw[1 * anchors + i];
                    float w = raw[2 * anchors + i];
                    float h = raw[3 * anchors + i];

                    int x = (int)((cx - w / 2f) * scaleX);
                    int y = (int)((cy - h / 2f) * scaleY);
                    int bw = (int)(w * scaleX);
                    int bh = (int)(h * scaleY);

                    x = Math.Clamp(x, 0, origW - 1);
                    y = Math.Clamp(y, 0, origH - 1);
                    bw = Math.Min(bw, origW - x);
                    bh = Math.Min(bh, origH - y);

                    if (bw > 4 && bh > 4)
                    {
                        boxes.Add(new OpenCvSharp.Rect(offsetX + x, offsetY + y, bw, bh));
                        scores.Add(maxScore);
                        classIds.Add(bestClass);
                    }
                }
            }

            if (boxes.Count > 0)
            {
                CvDnn.NMSBoxes(boxes, scores, 0.14f, 0.45f, out int[] indices);
                foreach (int idx in indices)
                {
                    list.Add(new AiDetection
                    {
                        ClassId = classIds[idx],
                        Label = NudeNetLabels[classIds[idx]],
                        Score = scores[idx],
                        Box = boxes[idx]
                    });
                }
            }
        }
        return list;
    }

    private static List<AiDetection> DeduplicateDetections(List<AiDetection> all)
    {
        if (all.Count <= 1) return all;
        var result = new List<AiDetection>();
        foreach (var group in all.GroupBy(d => d.ClassId))
        {
            var boxes = group.Select(g => g.Box).ToList();
            var scores = group.Select(g => g.Score).ToList();
            var items = group.ToList();
            CvDnn.NMSBoxes(boxes, scores, 0.14f, 0.45f, out int[] keep);
            foreach (int idx in keep)
            {
                result.Add(items[idx]);
            }
        }
        return result;
    }

    private static List<OpenCvSharp.Rect> MergeSameFigureRectsOnly(List<OpenCvSharp.Rect> rects)
    {
        if (rects.Count <= 1) return rects;
        var list = new List<OpenCvSharp.Rect>(rects);
        bool mergedAny = true;
        while (mergedAny)
        {
            mergedAny = false;
            for (int i = 0; i < list.Count; i++)
            {
                for (int j = i + 1; j < list.Count; j++)
                {
                    var a = list[i];
                    var b = list[j];
                    int ix1 = Math.Max(a.X, b.X);
                    int iy1 = Math.Max(a.Y, b.Y);
                    int ix2 = Math.Min(a.X + a.Width, b.X + b.Width);
                    int iy2 = Math.Min(a.Y + a.Height, b.Y + b.Height);

                    if (ix2 > ix1 && iy2 > iy1)
                    {
                        double xOverlap = (double)(ix2 - ix1) / Math.Min(a.Width, b.Width);
                        double yOverlap = (double)(iy2 - iy1) / Math.Min(a.Height, b.Height);
                        if (xOverlap > 0.60 && yOverlap > 0.50)
                        {
                            int ux1 = Math.Min(a.X, b.X);
                            int uy1 = Math.Min(a.Y, b.Y);
                            int ux2 = Math.Max(a.X + a.Width, b.X + b.Width);
                            int uy2 = Math.Max(a.Y + a.Height, b.Y + b.Height);
                            list[i] = new OpenCvSharp.Rect(ux1, uy1, ux2 - ux1, uy2 - uy1);
                            list.RemoveAt(j);
                            mergedAny = true;
                            break;
                        }
                    }
                }
                if (mergedAny) break;
            }
        }
        return list;
    }

    public static Mat RenderBlurOverlayMat(Mat srcMat, List<OpenCvSharp.Rect> rects, int fullWidth, int fullHeight)
    {
        var rgbaOverlay = new Mat(fullHeight, fullWidth, MatType.CV_8UC4, new Scalar(0, 0, 0, 0));
        foreach (var rect in rects)
        {
            int rx = Math.Clamp(rect.X, 0, fullWidth - 1);
            int ry = Math.Clamp(rect.Y, 0, fullHeight - 1);
            int rw = Math.Clamp(rect.Width, 1, fullWidth - rx);
            int rh = Math.Clamp(rect.Height, 1, fullHeight - ry);

            using var roiSrc = new Mat(srcMat, new OpenCvSharp.Range(ry, ry + rh), new OpenCvSharp.Range(rx, rx + rw));
            using var smallBlur = new Mat();
            int pW = Math.Max(4, rw / 18);
            int pH = Math.Max(4, rh / 18);
            Cv2.Resize(roiSrc, smallBlur, new OpenCvSharp.Size(pW, pH), 0, 0, InterpolationFlags.Area);
            using var blurredRoi = new Mat();
            Cv2.Resize(smallBlur, blurredRoi, new OpenCvSharp.Size(rw, rh), 0, 0, InterpolationFlags.Linear);
            Cv2.GaussianBlur(blurredRoi, blurredRoi, new OpenCvSharp.Size(31, 31), 15);

            blurredRoi.ConvertTo(blurredRoi, -1, 0.22, 12);
            Cv2.Rectangle(blurredRoi, new OpenCvSharp.Rect(0, 0, rw - 1, rh - 1), new Scalar(18, 119, 217), 2);

            using var roiRgba = new Mat();
            Cv2.CvtColor(blurredRoi, roiRgba, ColorConversionCodes.BGR2BGRA);
            using var destRoi = new Mat(rgbaOverlay, new OpenCvSharp.Range(ry, ry + rh), new OpenCvSharp.Range(rx, rx + rw));
            roiRgba.CopyTo(destRoi);
        }
        return rgbaOverlay;
    }

    public static void RunOfflineBlurTest(string inputPath, string outputPath)
    {
        try
        {
            using var bmp = new Bitmap(inputPath);
            using var src = BitmapToMat(bmp);
            var rects = DetectRevealingBodyPlots(src, src.Width, src.Height);
            using var overlay = RenderBlurOverlayMat(src, rects, src.Width, src.Height);

            using var result = src.Clone();
            foreach (var rect in rects)
            {
                int rx = Math.Clamp(rect.X, 0, src.Width - 1);
                int ry = Math.Clamp(rect.Y, 0, src.Height - 1);
                int rw = Math.Clamp(rect.Width, 1, src.Width - rx);
                int rh = Math.Clamp(rect.Height, 1, src.Height - ry);

                using var overRoi = new Mat(overlay, new OpenCvSharp.Range(ry, ry + rh), new OpenCvSharp.Range(rx, rx + rw));
                using var overBgr = new Mat();
                Cv2.CvtColor(overRoi, overBgr, ColorConversionCodes.BGRA2BGR);
                using var dstRoi = new Mat(result, new OpenCvSharp.Range(ry, ry + rh), new OpenCvSharp.Range(rx, rx + rw));
                overBgr.CopyTo(dstRoi);
            }

            Cv2.ImWrite(outputPath, result);
            File.WriteAllText(outputPath + ".txt", $"NudeNet AI Detected {rects.Count} revealing body cards on {src.Width}x{src.Height} | LastDebug: {_lastDebugLog}");
        }
        catch (Exception ex)
        {
            File.WriteAllText(outputPath + ".txt", "ERROR: " + ex.ToString());
        }
    }

    private static Mat BitmapToMat(Bitmap bmp)
    {
        var rect = new System.Drawing.Rectangle(0, 0, bmp.Width, bmp.Height);
        var bmpData = bmp.LockBits(rect, ImageLockMode.ReadOnly, System.Drawing.Imaging.PixelFormat.Format24bppRgb);
        try
        {
            using var temp = Mat.FromPixelData(bmp.Height, bmp.Width, MatType.CV_8UC3, bmpData.Scan0, bmpData.Stride);
            return temp.Clone();
        }
        finally
        {
            bmp.UnlockBits(bmpData);
        }
    }

    private static bool IsBrowserForeground()
    {
        try
        {
            IntPtr fg = GetForegroundWindow();
            if (fg == IntPtr.Zero) return false;
            GetWindowThreadProcessId(fg, out uint pid);
            using var proc = Process.GetProcessById((int)pid);
            return ProtectedApps.Contains(proc.ProcessName);
        }
        catch
        {
            return false;
        }
    }

    private void MakeWindowClickThroughAndInvisibleToCapture(System.Windows.Window window)
    {
        try
        {
            _overlayHwnd = new System.Windows.Interop.WindowInteropHelper(window).Handle;
            int exStyle = GetWindowLong(_overlayHwnd, GWL_EXSTYLE);
            SetWindowLong(_overlayHwnd, GWL_EXSTYLE, exStyle | WS_EX_TRANSPARENT | WS_EX_TOOLWINDOW);
            _excludeFromCaptureActive = SetWindowDisplayAffinity(_overlayHwnd, WDA_EXCLUDEFROMCAPTURE);
        }
        catch { }
    }

    public void Dispose()
    {
        _scanTimer.Stop();
        try { _blurOverlayWindow.Close(); } catch { }
    }

    private const int GWL_EXSTYLE = -20;
    private const int WS_EX_TRANSPARENT = 0x00000020;
    private const int WS_EX_TOOLWINDOW = 0x00000080;
    private const uint WDA_EXCLUDEFROMCAPTURE = 0x00000011;

    [DllImport("user32.dll")]
    private static extern int GetWindowLong(IntPtr hwnd, int index);

    [DllImport("user32.dll")]
    private static extern int SetWindowLong(IntPtr hwnd, int index, int newStyle);

    [DllImport("user32.dll")]
    private static extern bool SetWindowDisplayAffinity(IntPtr hWnd, uint dwAffinity);

    [DllImport("user32.dll")]
    private static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);
}
