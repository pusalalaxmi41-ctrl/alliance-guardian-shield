using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Media.Imaging;
using QRCoder;

namespace GuardianPanic;

public class MobileSyncServer : IDisposable
{
    private readonly AppConfig _config;
    private readonly Func<bool> _getIsLocked;
    private readonly Func<int> _getRemainingSeconds;
    private readonly Func<string> _getLockReason;
    private readonly Action<int, string, bool> _onTriggerLock;
    private readonly Action<bool>? _onToggleBlur;

    private TcpListener? _tcpListener;
    private CancellationTokenSource? _cts;
    public int Port { get; } = 7788;

    public MobileSyncServer(
        AppConfig config,
        Func<bool> getIsLocked,
        Func<int> getRemainingSeconds,
        Func<string> getLockReason,
        Action<int, string, bool> onTriggerLock,
        Action<bool>? onToggleBlur = null)
    {
        _config = config;
        _getIsLocked = getIsLocked;
        _getRemainingSeconds = getRemainingSeconds;
        _getLockReason = getLockReason;
        _onTriggerLock = onTriggerLock;
        _onToggleBlur = onToggleBlur;
    }

    public void Start()
    {
        if (_tcpListener != null) return;
        _cts = new CancellationTokenSource();
        var token = _cts.Token;

        Task.Run(async () =>
        {
            try
            {
                var bindAddress = _config.EnableLegacyRemoteControl ? IPAddress.Any : IPAddress.Loopback;
                _tcpListener = new TcpListener(bindAddress, Port);
                _tcpListener.Start();

                while (!token.IsCancellationRequested)
                {
                    var client = await _tcpListener.AcceptTcpClientAsync(token);
                    _ = Task.Run(() => HandleClientAsync(client), token);
                }
            }
            catch
            {
                // Ignore listener stop
            }
        }, token);
    }

    public string GetPhoneAppUrl()
    {
        string ip = GetLocalLanIp();
        return $"http://{ip}:{Port}";
    }

    public static string GetLocalLanIp()
    {
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;

                var props = ni.GetIPProperties();
                foreach (var addr in props.UnicastAddresses)
                {
                    if (addr.Address.AddressFamily == AddressFamily.InterNetwork)
                    {
                        string ip = addr.Address.ToString();
                        if (!ip.StartsWith("169.254.") && !ip.StartsWith("127."))
                            return ip;
                    }
                }
            }
        }
        catch { }
        return "localhost";
    }

    public static BitmapImage GenerateQrCodeBitmap(string url)
    {
        using var qrGen = new QRCodeGenerator();
        using var qrData = qrGen.CreateQrCode(url, QRCodeGenerator.ECCLevel.Q);
        using var pngQr = new PngByteQRCode(qrData);
        byte[] bytes = pngQr.GetGraphic(10, new byte[] { 16, 185, 129, 255 }, new byte[] { 11, 15, 25, 255 });

        using var ms = new MemoryStream(bytes);
        var bmp = new BitmapImage();
        bmp.BeginInit();
        bmp.CacheOption = BitmapCacheOption.OnLoad;
        bmp.StreamSource = ms;
        bmp.EndInit();
        bmp.Freeze();
        return bmp;
    }

    private async Task HandleClientAsync(TcpClient client)
    {
        using (client)
        {
            try
            {
                using var stream = client.GetStream();
                using var reader = new StreamReader(stream, Encoding.UTF8, false, 4096, leaveOpen: true);

                string? requestLine = await reader.ReadLineAsync();
                if (string.IsNullOrEmpty(requestLine)) return;

                string[] parts = requestLine.Split(' ');
                string method = parts.Length > 0 ? parts[0] : "GET";
                string rawPath = parts.Length > 1 ? parts[1] : "/";

                int contentLength = 0;
                string? headerLine;
                while (!string.IsNullOrEmpty(headerLine = await reader.ReadLineAsync()))
                {
                    if (headerLine.StartsWith("Content-Length:", StringComparison.OrdinalIgnoreCase))
                    {
                        int.TryParse(headerLine.Substring(15).Trim(), out contentLength);
                    }
                }

                string body = "";
                if (contentLength > 0 && contentLength < 65536)
                {
                    char[] buf = new char[contentLength];
                    int read = 0;
                    while (read < contentLength)
                    {
                        int n = await reader.ReadAsync(buf, read, contentLength - read);
                        if (n <= 0) break;
                        read += n;
                    }
                    body = new string(buf, 0, read);
                }

                string pathOnly = rawPath.Split('?')[0].ToLowerInvariant();
                string query = rawPath.Contains('?') ? rawPath.Substring(rawPath.IndexOf('?') + 1) : "";

                if (pathOnly == "/api/phone-sync")
                {
                    var latest = AppConfig.Load();
                    string syncText = latest.BuildCompactSyncLine() + "\n";
                    await WriteResponseAsync(stream, "200 OK", "text/plain; charset=utf-8", Encoding.UTF8.GetBytes(syncText));
                }
                else if (pathOnly == "/api/phone-command")
                {
                    if (!_config.EnableLegacyRemoteControl)
                    {
                        string denied = JsonSerializer.Serialize(new { ok = false, error = "Legacy unauthenticated remote control is disabled." });
                        await WriteResponseAsync(stream, "403 Forbidden", "application/json; charset=utf-8", Encoding.UTF8.GetBytes(denied));
                        return;
                    }
                    var latest = AppConfig.Load();
                    string action = "";
                    int mins = 15;
                    int firstM = latest.PhoneFirstStrikeMinutes;
                    int secondM = latest.PhoneSecondStrikeMinutes;
                    string kw = "";
                    foreach (var kv in query.Split('&', StringSplitOptions.RemoveEmptyEntries))
                    {
                        if (kv.StartsWith("action=")) action = Uri.UnescapeDataString(kv.Substring(7)).ToLowerInvariant();
                        else if (kv.StartsWith("minutes=") && int.TryParse(kv.Substring(8), out int m)) mins = Math.Clamp(m, 1, 180);
                        else if (kv.StartsWith("first=") && int.TryParse(kv.Substring(6), out int f)) firstM = Math.Clamp(f, 1, 180);
                        else if (kv.StartsWith("second=") && int.TryParse(kv.Substring(7), out int s)) secondM = Math.Clamp(s, 1, 180);
                        else if (kv.StartsWith("kw=")) kw = Uri.UnescapeDataString(kv.Substring(3)).Trim().ToLowerInvariant();
                    }

                    long nowToken = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                    if (action == "unlock" || action == "stop")
                    {
                        latest.PhoneUnlockToken = nowToken;
                        _config.PhoneUnlockToken = nowToken;
                    }
                    else if (action == "pause")
                    {
                        latest.PhonePauseProtection = true;
                        latest.PhoneUnlockToken = nowToken;
                        _config.PhonePauseProtection = true;
                        _config.PhoneUnlockToken = nowToken;
                    }
                    else if (action == "resume")
                    {
                        latest.PhonePauseProtection = false;
                        _config.PhonePauseProtection = false;
                    }
                    else if (action == "lock")
                    {
                        latest.PhoneRemoteLockToken = nowToken;
                        latest.PhoneRemoteLockMinutes = mins;
                        latest.PhoneRemoteLockReason = $"Remote {mins}m Lock from Laptop";
                        _config.PhoneRemoteLockToken = nowToken;
                        _config.PhoneRemoteLockMinutes = mins;
                    }
                    else if ((action == "add_keyword" || action == "sync_keywords") && (!string.IsNullOrEmpty(kw) || query.Contains("kws=")))
                    {
                        string allKws = kw;
                        foreach (var kv in query.Split('&', StringSplitOptions.RemoveEmptyEntries))
                        {
                            if (kv.StartsWith("kws="))
                            {
                                allKws = Uri.UnescapeDataString(kv.Substring(4));
                            }
                        }
                        bool anyAdded = false;
                        foreach (var singleKw in allKws.Split(',', StringSplitOptions.RemoveEmptyEntries))
                        {
                            string clean = singleKw.Trim().ToLowerInvariant();
                            if (clean.Length >= 3)
                            {
                                if (!latest.CustomKeywords.Contains(clean, StringComparer.OrdinalIgnoreCase))
                                {
                                    latest.CustomKeywords.Add(clean);
                                    anyAdded = true;
                                }
                                if (!_config.CustomKeywords.Contains(clean, StringComparer.OrdinalIgnoreCase))
                                {
                                    _config.CustomKeywords.Add(clean);
                                }
                            }
                        }
                        if (anyAdded)
                        {
                            latest.Save();
                            latest.PublishPhoneSyncToCloud();
                        }
                    }
                    else if (action == "set_strikes")
                    {
                        latest.PhoneFirstStrikeMinutes = firstM;
                        latest.PhoneSecondStrikeMinutes = secondM;
                        _config.PhoneFirstStrikeMinutes = firstM;
                        _config.PhoneSecondStrikeMinutes = secondM;
                    }
                    else if (action == "blur_off")
                    {
                        latest.EnableLiveSkinImageBlur = false;
                        _config.EnableLiveSkinImageBlur = false;
                        _onToggleBlur?.Invoke(false);
                    }
                    else if (action == "blur_on")
                    {
                        latest.EnableLiveSkinImageBlur = true;
                        _config.EnableLiveSkinImageBlur = true;
                        _onToggleBlur?.Invoke(true);
                    }
                    else if (action == "blur_toggle")
                    {
                        bool next = !latest.EnableLiveSkinImageBlur;
                        latest.EnableLiveSkinImageBlur = next;
                        _config.EnableLiveSkinImageBlur = next;
                        _onToggleBlur?.Invoke(next);
                    }

                    latest.Save();
                    latest.PublishPhoneSyncToCloud();
                    string resJson = JsonSerializer.Serialize(new
                    {
                        ok = true,
                        action,
                        unlockToken = latest.PhoneUnlockToken,
                        pauseProtection = latest.PhonePauseProtection,
                        firstStrikeMinutes = latest.PhoneFirstStrikeMinutes,
                        secondStrikeMinutes = latest.PhoneSecondStrikeMinutes,
                        customKeywords = latest.CustomKeywords
                    });
                    await WriteResponseAsync(stream, "200 OK", "application/json; charset=utf-8", Encoding.UTF8.GetBytes(resJson));
                }
                else if (pathOnly == "/api/status")
                {
                    TimeSpan streak = DateTime.UtcNow - _config.StreakStartUtc;
                    var payload = new
                    {
                        isLocked = _getIsLocked(),
                        remainingSeconds = _getRemainingSeconds(),
                        lockReason = _getLockReason(),
                        userName = _config.UserName,
                        identityStatement = _config.IdentityStatement,
                        whyReasons = _config.WhyIStartedReasons,
                        affirmations = _config.Affirmations,
                        challenges = _config.ActionChallenges,
                        keywords = _config.GetAllKeywords().ToArray(),
                        streakDays = Math.Max(0, (int)streak.TotalDays),
                        streakHours = Math.Max(0, streak.Hours),
                        urgesDefeated = _config.UrgesDefeatedCount
                    };
                    string json = JsonSerializer.Serialize(payload);
                    await WriteResponseAsync(stream, "200 OK", "application/json; charset=utf-8", Encoding.UTF8.GetBytes(json));
                }
                else if (pathOnly == "/api/trigger")
                {
                    if (!_config.EnableLegacyRemoteControl)
                    {
                        string denied = JsonSerializer.Serialize(new { ok = false, error = "Legacy unauthenticated trigger endpoint is disabled." });
                        await WriteResponseAsync(stream, "403 Forbidden", "application/json; charset=utf-8", Encoding.UTF8.GetBytes(denied));
                        return;
                    }
                    int minutes = _config.AutoLockDurationMinutes;
                    string reason = "Phone Panic Shield Triggered";

                    // Parse query or body
                    if (query.Contains("minutes="))
                    {
                        foreach (var kv in query.Split('&'))
                        {
                            if (kv.StartsWith("minutes=") && int.TryParse(kv.Substring(8), out int m))
                                minutes = Math.Clamp(m, 1, 180);
                            else if (kv.StartsWith("reason="))
                                reason = Uri.UnescapeDataString(kv.Substring(7));
                        }
                    }
                    else if (!string.IsNullOrWhiteSpace(body))
                    {
                        try
                        {
                            using var doc = JsonDocument.Parse(body);
                            if (doc.RootElement.TryGetProperty("minutes", out var mProp))
                                minutes = Math.Clamp(mProp.GetInt32(), 1, 180);
                            if (doc.RootElement.TryGetProperty("reason", out var rProp) && rProp.GetString() is string rStr)
                                reason = rStr;
                        }
                        catch { }
                    }

                    _onTriggerLock(minutes, reason, true);

                    string json = JsonSerializer.Serialize(new { ok = true, minutes, reason });
                    await WriteResponseAsync(stream, "200 OK", "application/json; charset=utf-8", Encoding.UTF8.GetBytes(json));
                }
                else if (pathOnly == "/manifest.json")
                {
                    string manifest = """
                    {
                      "name": "Alliance Guardian Shield Pet",
                      "short_name": "GuardianShield",
                      "start_url": "/",
                      "display": "standalone",
                      "background_color": "#070A12",
                      "theme_color": "#10B981",
                      "orientation": "portrait",
                      "icons": [
                        {
                          "src": "/icon.png",
                          "sizes": "256x256",
                          "type": "image/png"
                        }
                      ]
                    }
                    """;
                    await WriteResponseAsync(stream, "200 OK", "application/manifest+json; charset=utf-8", Encoding.UTF8.GetBytes(manifest));
                }
                else if (pathOnly == "/allianceshield.apk" || pathOnly == "/download.apk" || pathOnly == "/apk")
                {
                    string apkPath = Path.Combine(
                        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                        "GuardianPanic",
                        "AllianceShield.apk");
                    if (!File.Exists(apkPath))
                    {
                        apkPath = @"C:\work\guardian-panic\AllianceShield.apk";
                    }
                    byte[] apkBytes = await File.ReadAllBytesAsync(apkPath);
                    await WriteResponseAsync(
                        stream,
                        "200 OK",
                        "application/vnd.android.package-archive",
                        apkBytes,
                        "Content-Disposition: attachment; filename=\"AllianceShield.apk\"\r\n");
                }
                else if (pathOnly == "/icon.png")
                {
                    string icoPath = Path.Combine(
                        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                        "GuardianPanic",
                        "alliance-shield.png");
                    if (!File.Exists(icoPath))
                    {
                        var bmpSrc = IconGenerator.CreateAllianceShieldImageSource();
                        var encoder = new PngBitmapEncoder();
                        encoder.Frames.Add(BitmapFrame.Create(bmpSrc));
                        using var fs = new FileStream(icoPath, FileMode.Create, FileAccess.Write);
                        encoder.Save(fs);
                    }
                    byte[] pngBytes = await File.ReadAllBytesAsync(icoPath);
                    await WriteResponseAsync(stream, "200 OK", "image/png", pngBytes);
                }
                else if (pathOnly == "/becoming" || pathOnly.StartsWith("/becoming/") || pathOnly.StartsWith("/_expo/") || pathOnly.StartsWith("/assets/"))
                {
                    string becomingDir = Path.Combine(AppContext.BaseDirectory, "becoming");
                    if (!Directory.Exists(becomingDir))
                    {
                        becomingDir = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "android-src", "assets", "becoming"));
                    }
                    string subPath;
                    if (pathOnly == "/becoming" || pathOnly == "/becoming/")
                    {
                        subPath = "index.html";
                    }
                    else if (pathOnly.StartsWith("/becoming/"))
                    {
                        subPath = pathOnly.Substring("/becoming/".Length);
                    }
                    else
                    {
                        subPath = pathOnly.TrimStart('/');
                    }

                    string localFilePath = Path.Combine(becomingDir, subPath.Replace('/', Path.DirectorySeparatorChar));
                    if (File.Exists(localFilePath))
                    {
                        string ext = Path.GetExtension(localFilePath).ToLowerInvariant();
                        string mime = ext switch
                        {
                            ".html" => "text/html; charset=utf-8",
                            ".js" => "application/javascript; charset=utf-8",
                            ".css" => "text/css; charset=utf-8",
                            ".json" => "application/json; charset=utf-8",
                            ".png" => "image/png",
                            ".jpg" or ".jpeg" => "image/jpeg",
                            ".ico" => "image/x-icon",
                            ".svg" => "image/svg+xml",
                            ".ttf" => "font/ttf",
                            ".woff" => "font/woff",
                            ".woff2" => "font/woff2",
                            _ => "application/octet-stream"
                        };
                        byte[] fileBytes = await File.ReadAllBytesAsync(localFilePath);
                        await WriteResponseAsync(stream, "200 OK", mime, fileBytes);
                    }
                    else
                    {
                        if (!Path.HasExtension(subPath) && File.Exists(Path.Combine(becomingDir, "index.html")))
                        {
                            byte[] indexBytes = await File.ReadAllBytesAsync(Path.Combine(becomingDir, "index.html"));
                            await WriteResponseAsync(stream, "200 OK", "text/html; charset=utf-8", indexBytes);
                        }
                        else
                        {
                            await WriteResponseAsync(stream, "404 Not Found", "text/plain", Encoding.UTF8.GetBytes("File Not Found"));
                        }
                    }
                }
                else
                {
                    string html = BuildMobileShieldWebAppHtml();
                    await WriteResponseAsync(stream, "200 OK", "text/html; charset=utf-8", Encoding.UTF8.GetBytes(html));
                }
            }
            catch
            {
                // Ignore client socket disconnects
            }
        }
    }

    private static async Task WriteResponseAsync(
        NetworkStream stream,
        string status,
        string contentType,
        byte[] content,
        string extraHeaders = "")
    {
        string headers =
            $"HTTP/1.1 {status}\r\n" +
            $"Content-Type: {contentType}\r\n" +
            $"Content-Length: {content.Length}\r\n" +
            extraHeaders +
            "Access-Control-Allow-Origin: *\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n";
        byte[] headerBytes = Encoding.UTF8.GetBytes(headers);
        await stream.WriteAsync(headerBytes, 0, headerBytes.Length);
        await stream.WriteAsync(content, 0, content.Length);
        await stream.FlushAsync();
    }

    private static string BuildMobileShieldWebAppHtml()
    {
        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no"/>
<meta name="theme-color" content="#070A12"/>
<meta name="apple-mobile-web-app-capable" content="yes"/>
<meta name="mobile-web-app-capable" content="yes"/>
<link rel="manifest" href="/manifest.json"/>
<link rel="icon" href="/icon.png"/>
<title>Alliance Shield Pet — Mobile Guardian</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; -webkit-tap-highlight-color: transparent; }
  body { background: radial-gradient(circle at 50% 15%, #131C31 0%, #070A12 80%); color: #F8FAFC; min-height: 100vh; overflow-x: hidden; padding-bottom: 110px; }
  .top-bar { display: flex; align-items: center; justify-content: space-between; padding: 16px 18px; background: rgba(15,23,42,0.9); border-bottom: 1px solid #1E293B; position: sticky; top: 0; z-index: 20; backdrop-filter: blur(10px); }
  .brand { display: flex; align-items: center; gap: 10px; }
  .brand img { width: 36px; height: 36px; border-radius: 50%; }
  .brand-title { font-weight: 800; font-size: 15px; letter-spacing: 0.4px; }
  .brand-sub { font-size: 11px; color: #10B981; font-weight: 700; }
  .streak-pill { background: #111827; border: 1px solid #334155; padding: 6px 12px; border-radius: 10px; font-size: 12px; font-weight: 700; color: #38BDF8; }
  .container { padding: 18px; max-width: 540px; margin: 0 auto; }
  .card { background: #0F172A; border: 1px solid #1E293B; border-radius: 18px; padding: 18px; margin-bottom: 16px; box-shadow: 0 8px 24px rgba(0,0,0,0.45); }
  .card-title { font-size: 11px; font-weight: 800; letter-spacing: 0.8px; color: #10B981; text-transform: uppercase; margin-bottom: 10px; }
  .panic-grid { display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 10px; margin-top: 10px; }
  .btn-panic { border: none; border-radius: 14px; padding: 16px 8px; color: white; font-weight: 800; font-size: 15px; cursor: pointer; display: flex; flex-direction: column; align-items: center; gap: 4px; box-shadow: 0 4px 14px rgba(220,38,38,0.35); transition: transform 0.12s; }
  .btn-panic:active { transform: scale(0.95); }
  .b5 { background: linear-gradient(135deg, #EF4444, #DC2626); }
  .b15 { background: linear-gradient(135deg, #DC2626, #991B1B); border: 1.5px solid #FCA5A5; }
  .b30 { background: linear-gradient(135deg, #991B1B, #7F1D1D); }
  .guard-input { width: 100%; background: #070A12; border: 1.5px solid #334155; border-radius: 12px; padding: 13px 14px; color: white; font-size: 14px; outline: none; }
  .guard-input:focus { border-color: #10B981; }
  .mirror-box { position: relative; width: 100%; height: 250px; background: #05080F; border: 2px solid #38BDF8; border-radius: 16px; overflow: hidden; margin-top: 8px; }
  #selfieVideo { width: 100%; height: 100%; object-fit: cover; transform: scaleX(-1); }
  .mirror-overlay { position: absolute; bottom: 0; left: 0; right: 0; background: rgba(11,15,25,0.88); border-top: 1.5px solid #10B981; padding: 12px; text-align: center; }
  .mirror-label { font-size: 10px; font-weight: 800; color: #34D399; letter-spacing: 0.6px; }
  .mirror-quote { font-size: 14px; font-weight: 700; color: #FFFFFF; margin-top: 4px; }
  .why-item { display: flex; gap: 10px; margin-bottom: 10px; font-size: 14px; line-height: 1.45; color: #E2E8F0; }
  .why-star { color: #FBBF24; font-weight: bold; }

  /* Floating Circular Shield Pet on Phone */
  .pet-wrapper { position: fixed; bottom: 18px; right: 18px; z-index: 90; display: flex; flex-direction: column; align-items: flex-end; gap: 8px; }
  .pet-bubble { background: rgba(15,23,42,0.95); border: 1.5px solid #10B981; color: #ECFDF5; padding: 8px 13px; border-radius: 14px; font-size: 12px; font-weight: 600; max-width: 230px; box-shadow: 0 6px 18px rgba(0,0,0,0.6); }
  .pet-orb { width: 68px; height: 68px; border-radius: 50%; background: radial-gradient(circle, #1E293B, #0F172A); border: 2.5px solid #10B981; box-shadow: 0 0 18px rgba(16,185,129,0.55); display: flex; align-items: center; justify-content: center; cursor: pointer; animation: pulse 2.4s infinite ease-in-out; }
  .pet-orb img { width: 54px; height: 54px; border-radius: 50%; }
  @keyframes pulse { 0%, 100% { transform: scale(1); } 50% { transform: scale(1.06); } }

  /* Pop-Up Rectangular Bar when Circular Pet is Tapped */
  .pet-expanded { display: none; background: rgba(15,23,42,0.98); border: 2px solid #10B981; border-radius: 18px; padding: 14px; width: 295px; box-shadow: 0 10px 30px rgba(0,0,0,0.85); }
  .pet-exp-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px; font-size: 11px; font-weight: 800; color: #F8FAFC; }

  /* UNBYPASSABLE FULL-SCREEN MOBILE LOCK OVERLAY */
  #lockOverlay { display: none; position: fixed; inset: 0; z-index: 9999; background: radial-gradient(circle at 50% 20%, #162038 0%, #05070D 85%); padding: 20px 18px; overflow-y: auto; flex-direction: column; justify-content: space-between; }
  .lock-badge { background: rgba(239,68,68,0.18); border: 1px solid #EF4444; color: #FCA5A5; padding: 10px 14px; border-radius: 12px; font-size: 12px; font-weight: 800; text-align: center; }
  .lock-timer { font-size: 68px; font-weight: 900; text-align: center; font-family: monospace; color: #FFFFFF; margin: 10px 0; letter-spacing: 2px; }
  .breath-bar { background: #131E36; border: 1px solid #253963; border-radius: 14px; padding: 12px; text-align: center; font-size: 14px; font-weight: 700; color: #7DD3FC; margin-bottom: 12px; }
</style>
</head>
<body>

<div class="top-bar">
  <div class="brand">
    <img src="/icon.png" alt="Shield"/>
    <div>
      <div class="brand-title">ALLIANCE SHIELD PET</div>
      <div class="brand-sub">● PHONE + LAPTOP 2-WAY GUARDIAN</div>
    </div>
  </div>
  <div style="display:flex; gap:8px; align-items:center;">
    <a href="/becoming" style="background:#D97706; color:white; text-decoration:none; padding:6px 12px; border-radius:10px; font-size:12px; font-weight:800;">🌱 Becoming</a>
    <div class="streak-pill" id="streakBadge">Streak: 0d 0h</div>
  </div>
</div>

<div class="container">
  <!-- Direct Android APK Download Banner -->
  <div class="card" style="background:linear-gradient(135deg,#064E3B,#0F172A); border:2px solid #10B981;">
    <div class="card-title" style="color:#6EE7B7;">📲 NATIVE ANDROID APK INSTALLER READY</div>
    <p style="font-size:13px; color:#ECFDF5; margin-bottom:12px; line-height:1.45;">Download and install the real native <b>AllianceShield.apk</b> onto your Android phone (includes system-wide Accessibility Keyword & Incognito Blocker):</p>
    <a href="/AllianceShield.apk" download="AllianceShield.apk" style="display:block; text-align:center; background:#10B981; color:#052E16; font-weight:900; font-size:15px; padding:14px; border-radius:12px; text-decoration:none; box-shadow:0 4px 15px rgba(16,185,129,0.4);">⬇ DOWNLOAD ALLIANCESHIELD.APK</a>
  </div>

  <!-- AI Revealing Image Blur Remote Control Card -->
  <div class="card" style="border-color:#10B981;">
    <div class="card-title" style="color:#34D399;">🌫 AI REVEALING IMAGE BLUR SHIELD (REMOTE CONTROL)</div>
    <p style="font-size:13px; color:#CBD5E1; margin-bottom:10px;">Instantly Turn OFF or Turn ON the live AI image blur shield on your laptop & browser directly from your phone:</p>
    <div style="display:grid; grid-template-columns:1fr 1fr; gap:10px;">
      <button class="btn-panic b5" style="background:#991B1B; border:1px solid #EF4444;" onclick="fetch('/api/phone-command?action=blur_off').then(()=>alert('AI Image Blur Turned OFF!'))"><span>🚫 Turn OFF Blur</span><small style="font-size:10px;opacity:0.85;">Disable Blur</small></button>
      <button class="btn-panic b15" style="background:#065F46; border:1px solid #10B981;" onclick="fetch('/api/phone-command?action=blur_on').then(()=>alert('AI Image Blur Turned ON!'))"><span>✅ Turn ON Blur</span><small style="font-size:10px;opacity:0.85;">Enable Blur</small></button>
    </div>
  </div>

  <!-- Instant Panic Lock Card -->
  <div class="card" style="border-color:#EF4444;">
    <div class="card-title" style="color:#FCA5A5;">⚡ INSTANT 2-WAY PANIC BUTTON (LOCKS PHONE & LAPTOP)</div>
    <p style="font-size:13px; color:#CBD5E1;">Tap 5, 15, or 30 minutes below (or tap your floating Circular Shield Pet) to immediately lock both your phone and your laptop.</p>
    <div class="panic-grid">
      <button class="btn-panic b5" onclick="triggerPanic(5, 'Mobile 5-Min Panic Button')"><span>⚡ 5m</span><small style="font-size:10px;opacity:0.85;">Quick Reset</small></button>
      <button class="btn-panic b15" onclick="triggerPanic(15, 'Mobile 15-Min Panic Button')"><span>🛡 15m</span><small style="font-size:10px;opacity:0.85;">Full Shield</small></button>
      <button class="btn-panic b30" onclick="triggerPanic(30, 'Mobile 30-Min Panic Button')"><span>🔒 30m</span><small style="font-size:10px;opacity:0.85;">Deep Lock</small></button>
    </div>
  </div>

  <!-- Live Front Camera Self-Mirror & Affirmations -->
  <div class="card">
    <div style="display:flex; justify-content:space-between; align-items:center;">
      <div class="card-title">📷 LOOK IN YOUR EYES & REPEAT AFFIRMATION</div>
      <button onclick="nextAffirmation()" style="background:#059669; color:white; border:none; border-radius:8px; padding:5px 10px; font-size:11px; font-weight:700;">Next ➔</button>
    </div>
    <div class="mirror-box">
      <video id="selfieVideo" autoplay playsinline muted></video>
      <div class="mirror-overlay">
        <div class="mirror-label">LOOK AT YOUR FACE & SPEAK OUT LOUD:</div>
        <div class="mirror-quote" id="mainMirrorQuote">"I am in full command of my mind, my energy, and my future."</div>
      </div>
    </div>
  </div>

  <!-- Safe Search / Keyword Detector Input -->
  <div class="card">
    <div class="card-title">🔍 PROTECTED KEYWORD & URL DETECTOR</div>
    <p style="font-size:12px; color:#94A3B8; margin-bottom:8px;">Monitors for trigger keywords (hentai, porn, russian sex, xxx, incognito). If typed or pasted here, it immediately triggers the 15-minute lock on both devices:</p>
    <input type="text" id="safeSearchInput" class="guard-input" placeholder="Protected search or URL check..." oninput="checkInputKeywords(this.value)"/>
  </div>

  <!-- Identity & Why I Started -->
  <div class="card">
    <div class="card-title" style="color:#60A5FA;">👑 WHO YOU ARE RIGHT NOW</div>
    <p id="identityText" style="font-size:15px; font-weight:700; line-height:1.5; color:#F8FAFC; margin-bottom:14px;"></p>
    <div class="card-title" style="color:#F59E0B;">✦ WHY YOU STARTED</div>
    <div id="whyList"></div>
  </div>

  <!-- Install to Phone Home Screen Tip -->
  <div class="card" style="background:#111827; border-color:#38BDF8;">
    <div class="card-title" style="color:#38BDF8;">📲 INSTALL AS NATIVE PHONE APP</div>
    <p style="font-size:12.5px; color:#CBD5E1; line-height:1.5;">Tap your phone browser menu (<b>⋮</b> in Chrome/Edge) and tap <b>"Add to Home screen" / "Install App"</b>. It will install the <b>Alliance Shield Pet</b> icon directly onto your phone launcher!</p>
  </div>
</div>

<!-- Floating Circular Shield Pet (Pops into Rectangular 5m/15m/30m Chooser) -->
<div class="pet-wrapper">
  <div id="petBubble" class="pet-bubble">🛡 Tap me to pop open 5m / 15m / 30m Shield!</div>
  <div id="petCircle" class="pet-orb" onclick="expandPet()">
    <img src="/icon.png" alt="Shield Pet"/>
  </div>
  <div id="petRect" class="pet-expanded">
    <div class="pet-exp-header">
      <span>🛡 SHIELD PET — CHOOSE LOCK</span>
      <button onclick="collapsePet()" style="background:#1E293B; color:#94A3B8; border:none; border-radius:6px; padding:2px 8px; font-weight:bold;">✕</button>
    </div>
    <div class="panic-grid">
      <button class="btn-panic b5" style="padding:10px 4px; font-size:13px;" onclick="triggerPanic(5, 'Phone Pet 5m Lock')">⚡ 5m</button>
      <button class="btn-panic b15" style="padding:10px 4px; font-size:13px;" onclick="triggerPanic(15, 'Phone Pet 15m Lock')">🛡 15m</button>
      <button class="btn-panic b30" style="padding:10px 4px; font-size:13px;" onclick="triggerPanic(30, 'Phone Pet 30m Lock')">🔒 30m</button>
    </div>
  </div>
</div>

<!-- Full-Screen Unbypassable Lock Screen Overlay -->
<div id="lockOverlay">
  <div>
    <div class="lock-badge" id="lockReasonText">🛡 GUARDIAN SHIELD ENGAGED — PHONE & LAPTOP LOCKED</div>
    <div class="lock-timer" id="lockTimerText">15:00</div>
    <div class="breath-bar" id="breathText">🫁 Box Breath: Inhale Slowly Through Nose... (4s)</div>

    <div class="mirror-box" style="height:230px; margin-bottom:14px;">
      <video id="lockSelfieVideo" autoplay playsinline muted style="width:100%; height:100%; object-fit:cover; transform:scaleX(-1);"></video>
      <div class="mirror-overlay">
        <div class="mirror-label">LOOK IN YOUR EYES & REPEAT OUT LOUD:</div>
        <div class="mirror-quote" id="lockMirrorQuote">"I am in full command of my mind, my energy, and my future."</div>
      </div>
    </div>

    <div class="card" style="margin-bottom:10px;">
      <div class="card-title" style="color:#F59E0B;">IMMEDIATE PHYSICAL ACTION</div>
      <p id="lockChallengeText" style="font-size:14.5px; font-weight:700; color:#ECFDF5;">Do 20 pushups right now to reset your nervous system.</p>
    </div>
  </div>

  <div style="display:flex; gap:10px; justify-content:center;">
    <button onclick="nextAffirmation()" style="flex:1; background:#059669; color:white; border:none; border-radius:12px; padding:14px; font-weight:800;">Next Affirmation ➔</button>
    <button onclick="triggerPanic(5, 'Extended +5m from Phone')" style="background:#1E293B; color:#E2E8F0; border:none; border-radius:12px; padding:14px; font-weight:700;">+5 Min</button>
  </div>
</div>

<script>
let appData = {
  affirmations: ["This urge is just a temporary chemical wave. It will peak and pass—I remain in control."],
  whyReasons: [],
  challenges: ["Do 20 pushups right now to reset your nervous system."],
  keywords: ["hentai", "porn", "russian sex", "xxx", "pornhub", "xvideos", "xnxx", "incognito", "inprivate"]
};
let affIdx = 0;
let localLockUntil = Number(localStorage.getItem('guardian_lock_until') || 0);
let breathStep = 0;

function expandPet() {
  document.getElementById('petCircle').style.display = 'none';
  document.getElementById('petBubble').style.display = 'none';
  document.getElementById('petRect').style.display = 'block';
}
function collapsePet() {
  document.getElementById('petRect').style.display = 'none';
  document.getElementById('petCircle').style.display = 'flex';
  document.getElementById('petBubble').style.display = 'block';
}

async function startCameras() {
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'user' }, audio: false });
    document.getElementById('selfieVideo').srcObject = stream;
    document.getElementById('lockSelfieVideo').srcObject = stream;
  } catch (e) {}
}
startCameras();

function nextAffirmation() {
  if (!appData.affirmations || appData.affirmations.length === 0) return;
  affIdx = (affIdx + 1) % appData.affirmations.length;
  const q = '"' + appData.affirmations[affIdx] + '"';
  document.getElementById('mainMirrorQuote').innerText = q;
  document.getElementById('lockMirrorQuote').innerText = q;
}

function checkInputKeywords(val) {
  const lower = (val || '').toLowerCase();
  for (const kw of appData.keywords) {
    if (kw && kw.length >= 3 && lower.includes(kw)) {
      document.getElementById('safeSearchInput').value = '';
      triggerPanic(15, 'Mobile Restricted Keyword Detected ("' + kw + '")');
      return;
    }
  }
}

async function triggerPanic(minutes, reason) {
  collapsePet();
  const target = Date.now() + minutes * 60 * 1000;
  if (target > localLockUntil) {
    localLockUntil = target;
    localStorage.setItem('guardian_lock_until', String(localLockUntil));
  }
  try {
    if (document.documentElement.requestFullscreen) {
      document.documentElement.requestFullscreen().catch(()=>{});
    }
  } catch(e){}
  try {
    await fetch('/api/trigger?minutes=' + minutes + '&reason=' + encodeURIComponent(reason), { method: 'POST' });
  } catch (e) {}
  syncStatus();
}

function formatSecs(sec) {
  sec = Math.max(0, Math.floor(sec));
  const m = String(Math.floor(sec / 60)).padStart(2, '0');
  const s = String(sec % 60).padStart(2, '0');
  return m + ':' + s;
}

async function syncStatus() {
  try {
    const res = await fetch('/api/status');
    const data = await res.json();
    appData = data;
    document.getElementById('streakBadge').innerText = 'Streak: ' + data.streakDays + 'd ' + data.streakHours + 'h | Won: ' + data.urgesDefeated;
    document.getElementById('identityText').innerText = data.identityStatement || '';

    const whyContainer = document.getElementById('whyList');
    if (whyContainer.children.length === 0 && data.whyReasons) {
      whyContainer.innerHTML = data.whyReasons.map(r => '<div class="why-item"><span class="why-star">✦</span><span>' + r + '</span></div>').join('');
    }

    let remSec = data.isLocked ? data.remainingSeconds : 0;
    const localRem = (localLockUntil - Date.now()) / 1000;
    if (localRem > remSec) remSec = localRem;

    const overlay = document.getElementById('lockOverlay');
    if (remSec > 0) {
      overlay.style.display = 'flex';
      document.getElementById('lockTimerText').innerText = formatSecs(remSec);
      document.getElementById('lockReasonText').innerText = '🛡 ' + (data.lockReason || 'GUARDIAN SHIELD LOCKED');
    } else {
      overlay.style.display = 'none';
      localStorage.removeItem('guardian_lock_until');
    }
  } catch (e) {
    const localRem = (localLockUntil - Date.now()) / 1000;
    const overlay = document.getElementById('lockOverlay');
    if (localRem > 0) {
      overlay.style.display = 'flex';
      document.getElementById('lockTimerText').innerText = formatSecs(localRem);
    } else {
      overlay.style.display = 'none';
    }
  }
}

setInterval(() => {
  breathStep = (breathStep + 1) % 16;
  const phase = Math.floor(breathStep / 4);
  const left = 4 - (breathStep % 4);
  const phases = [
    '🫁 Box Breath: Inhale Slowly... (' + left + 's)',
    '🫁 Box Breath: Hold Gently... (' + left + 's)',
    '🫁 Box Breath: Exhale Completely... (' + left + 's)',
    '🫁 Box Breath: Stay Grounded... (' + left + 's)'
  ];
  document.getElementById('breathText').innerText = phases[phase];
  syncStatus();
}, 1000);

syncStatus();
</script>
</body>
</html>
""";
    }

    public void Dispose()
    {
        try
        {
            _cts?.Cancel();
            _tcpListener?.Stop();
        }
        catch { }
    }
}
