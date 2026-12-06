using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Windows.Media.Imaging;

namespace GuardianPanic;

public static class IconGenerator
{
    public static Icon CreateAllianceShieldIcon()
    {
        using var bmp = DrawAllianceShieldBitmap(256);
        using var ms = new MemoryStream();
        WriteIcoToStream(bmp, ms);
        ms.Position = 0;
        return new Icon(ms);
    }

    public static void SaveShieldIcoFile(string filePath)
    {
        try
        {
            using var bmp = DrawAllianceShieldBitmap(256);
            using var fs = new FileStream(filePath, FileMode.Create, FileAccess.Write);
            WriteIcoToStream(bmp, fs);
        }
        catch { }
    }

    public static BitmapImage CreateAllianceShieldImageSource()
    {
        using var bmp = DrawAllianceShieldBitmap(256);
        using var ms = new MemoryStream();
        bmp.Save(ms, ImageFormat.Png);
        ms.Position = 0;
        var img = new BitmapImage();
        img.BeginInit();
        img.CacheOption = BitmapCacheOption.OnLoad;
        img.StreamSource = ms;
        img.EndInit();
        img.Freeze();
        return img;
    }

    private static Bitmap DrawAllianceShieldBitmap(int size)
    {
        var bmp = new Bitmap(size, size, PixelFormat.Format32bppArgb);
        using var g = Graphics.FromImage(bmp);
        g.SmoothingMode = SmoothingMode.AntiAlias;
        g.InterpolationMode = InterpolationMode.HighQualityBicubic;
        g.Clear(Color.Transparent);

        // 1. Circular dark obsidian badge with glowing emerald/cyan rim
        using (var bgBrush = new LinearGradientBrush(
            new Rectangle(10, 10, 236, 236),
            Color.FromArgb(255, 11, 18, 33),
            Color.FromArgb(255, 20, 32, 58),
            LinearGradientMode.ForwardDiagonal))
        {
            g.FillEllipse(bgBrush, 10, 10, 236, 236);
        }

        using (var outerRingPen = new Pen(Color.FromArgb(255, 16, 185, 129), 7f))
        {
            g.DrawEllipse(outerRingPen, 13, 13, 230, 230);
        }

        // 2. Classic Heraldic Alliance Shield Crest
        using var shieldPath = new GraphicsPath();
        shieldPath.AddBezier(128, 34, 168, 42, 198, 52, 206, 62);
        shieldPath.AddBezier(206, 62, 206, 134, 182, 186, 128, 224);
        shieldPath.AddBezier(128, 224, 74, 186, 50, 134, 50, 62);
        shieldPath.AddBezier(50, 62, 58, 52, 88, 42, 128, 34);
        shieldPath.CloseFigure();

        using (var shieldGrad = new LinearGradientBrush(
            new Rectangle(48, 34, 160, 192),
            Color.FromArgb(255, 16, 185, 129),  // Emerald top
            Color.FromArgb(255, 3, 105, 161),   // Deep Cyber Blue bottom
            LinearGradientMode.Vertical))
        {
            g.FillPath(shieldGrad, shieldPath);
        }

        // Inner left half highlight for 3D metallic shield look
        using var leftHalfClip = new Region(new Rectangle(0, 0, 128, 256));
        var oldClip = g.Clip;
        g.Clip = leftHalfClip;
        using (var highlightBrush = new SolidBrush(Color.FromArgb(38, 255, 255, 255)))
        {
            g.FillPath(highlightBrush, shieldPath);
        }
        g.Clip = oldClip;

        // Metallic Gold/Silver Shield Border
        using (var borderPen = new Pen(Color.FromArgb(255, 226, 232, 240), 6.5f) { LineJoin = LineJoin.Round })
        {
            g.DrawPath(borderPen, shieldPath);
        }

        // 3. Center Padlock & Glowing Pet Eyes on the Shield
        // Shackle of the lock at the top of the center crest
        using (var shacklePen = new Pen(Color.FromArgb(230, 255, 255, 255), 8f))
        {
            g.DrawArc(shacklePen, 104, 72, 48, 44, 180, 180);
        }

        // Lock body / visor housing the companion's glowing eyes
        using var visorPath = RoundedRect(new Rectangle(82, 96, 92, 64), 18);
        using (var visorBrush = new SolidBrush(Color.FromArgb(235, 15, 23, 42)))
        {
            g.FillPath(visorBrush, visorPath);
        }
        using (var visorBorder = new Pen(Color.FromArgb(255, 56, 189, 248), 3f))
        {
            g.DrawPath(visorBorder, visorPath);
        }

        // Expressive glowing eyes inside the shield visor
        using (var eyeGlow = new SolidBrush(Color.FromArgb(255, 56, 189, 248)))
        {
            g.FillEllipse(eyeGlow, 98, 112, 20, 26);
            g.FillEllipse(eyeGlow, 138, 112, 20, 26);
        }
        using (var pupilSparkle = new SolidBrush(Color.White))
        {
            g.FillEllipse(pupilSparkle, 103, 116, 8, 10);
            g.FillEllipse(pupilSparkle, 143, 116, 8, 10);
        }

        // Keyhole / Energy core below visor
        using (var coreBrush = new SolidBrush(Color.FromArgb(255, 250, 204, 21)))
        {
            g.FillEllipse(coreBrush, 120, 172, 16, 16);
            PointF[] keySlot =
            {
                new PointF(124, 182),
                new PointF(132, 182),
                new PointF(135, 200),
                new PointF(121, 200)
            };
            g.FillPolygon(coreBrush, keySlot);
        }

        return bmp;
    }

    private static GraphicsPath RoundedRect(Rectangle bounds, int radius)
    {
        int diameter = radius * 2;
        var arc = new Rectangle(bounds.Location, new Size(diameter, diameter));
        var path = new GraphicsPath();
        path.AddArc(arc, 180, 90);
        arc.X = bounds.Right - diameter;
        path.AddArc(arc, 270, 90);
        arc.Y = bounds.Bottom - diameter;
        path.AddArc(arc, 0, 90);
        arc.X = bounds.Left;
        path.AddArc(arc, 90, 90);
        path.CloseFigure();
        return path;
    }

    private static void WriteIcoToStream(Bitmap bmp, Stream output)
    {
        using var pngStream = new MemoryStream();
        bmp.Save(pngStream, ImageFormat.Png);
        byte[] pngBytes = pngStream.ToArray();

        using var bw = new BinaryWriter(output, System.Text.Encoding.UTF8, leaveOpen: true);
        bw.Write((short)0);
        bw.Write((short)1);
        bw.Write((short)1);
        bw.Write((byte)0);
        bw.Write((byte)0);
        bw.Write((byte)0);
        bw.Write((byte)0);
        bw.Write((short)1);
        bw.Write((short)32);
        bw.Write(pngBytes.Length);
        bw.Write(22);
        bw.Write(pngBytes);
    }
}
