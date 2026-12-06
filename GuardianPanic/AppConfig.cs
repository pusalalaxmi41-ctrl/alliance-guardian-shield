using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;

namespace GuardianPanic;

public class TriggerEvent
{
    public DateTime Timestamp { get; set; } = DateTime.Now;
    public string Reason { get; set; } = "";
    public int DurationMinutes { get; set; }
    public bool WasAutoTriggered { get; set; }
}

public class AppConfig
{
    public string UserName { get; set; } = "Champion";
    public string IdentityStatement { get; set; } =
        "I am in full command of my mind, my energy, and my future. I do not trade my long-term purpose, self-respect, and clarity for a hollow, temporary distraction.";

    public List<string> WhyIStartedReasons { get; set; } = new()
    {
        "To reclaim my mental sharpness, deep focus, and relentless ambition.",
        "To live with 100% integrity—the same person in private as I am in public.",
        "To protect my dopamine baseline, confidence, and real-world relationships.",
        "Because every urge I defeat makes me stronger, calmer, and more unstoppable.",
        "To build a life I am genuinely proud of every single morning."
    };

    public List<string> Affirmations { get; set; } = new()
    {
        "This urge is just a temporary chemical wave. It will peak and pass—I remain in control.",
        "I am building discipline right now. The discomfort I feel is my brain rewiring for greatness.",
        "I choose self-respect over regret. Tomorrow's version of me is thanking me right now.",
        "My attention is my most valuable currency. I refuse to give it away to pixels.",
        "Close your eyes, take 5 slow breaths, stand up, and drink a glass of water. You've already won."
    };

    public List<string> ActionChallenges { get; set; } = new()
    {
        "Do 20 pushups right now to reset your nervous system.",
        "Take 6 slow, deep box breaths (4s inhale, 4s hold, 4s exhale, 4s hold).",
        "Stand up, walk away from the screen, and drink a full glass of cold water.",
        "Write down the #1 most important goal you want to accomplish this week.",
        "Splash cold water on your face and stretch your shoulders for 60 seconds."
    };

    public List<string> CustomKeywords { get; set; } = new();
    public int AutoLockDurationMinutes { get; set; } = 15;
    public bool EnforceBrowserGuestIncognitoDisable { get; set; } = true;
    public bool AutoStartOnBoot { get; set; } = true;
    public bool KillOffendingBrowserOnTrigger { get; set; } = true;
    public bool EnableLiveSkinImageBlur { get; set; } = false;
    public bool HideFloatingPetWidget { get; set; } = false;
    // Disabled by default during cutover to authenticated device pairing
    public bool EnableLegacyRemoteControl { get; set; } = false;

    // Persistent lock state in case of reboot or hard power-off during active lock
    public bool IsCurrentlyLocked { get; set; } = false;
    public int ActiveLockRemainingSeconds { get; set; } = 0;
    public DateTime? ActiveLockEndTimeUtc { get; set; } = null;
    public string ActiveLockReason { get; set; } = "";
    public int ActiveLockTotalSeconds { get; set; } = 0;

    // Live Remote Phone Control (controlled from Laptop / Chat without reinstalling APK)
    public long PhoneUnlockToken { get; set; } = 0;
    public bool PhonePauseProtection { get; set; } = false;
    public int PhoneFirstStrikeMinutes { get; set; } = 15;
    public int PhoneSecondStrikeMinutes { get; set; } = 30;
    public long PhoneRemoteLockToken { get; set; } = 0;
    public int PhoneRemoteLockMinutes { get; set; } = 15;
    public string PhoneRemoteLockReason { get; set; } = "Remote Lock from Laptop";

    // Stats
    public DateTime StreakStartUtc { get; set; } = DateTime.UtcNow;
    public int UrgesDefeatedCount { get; set; } = 0;
    public List<TriggerEvent> History { get; set; } = new();

    // Comprehensive built-in adult/bypass + soft-trigger keyword list (case-insensitive)
    public static readonly string[] BuiltInKeywords = new[]
    {
        "hentai", "porn", "russian sex", "russiansex", "xxx",
        "pornhub", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "spankbang",
        "eporner", "hqporner", "brazzers", "onlyfans", "chaturbate", "stripchat",
        "cam4", "bongacams", "livejasmin", "rule34", "nhentai", "hanime",
        "erome", "fapello", "motherless", "beeg", "tnaflix", "daftsex", "sxyprn",
        "vjav", "javhd", "missav", "nsfw", "sexvideo", "adultvideo", "sex video",
        "camgirl", "nude", "naked", "boobs", "breast", "breasts", "milf", "hardcore", "erotic", "fap",
        "masturbat", "incognito", "inprivate",
        // Girl / Female / Body / Clothing / Search-trigger keywords (Pinterest, YouTube, Chrome, etc.)
        "girl", "girls", "woman", "women", "female", "females", "lady", "ladies",
        "babe", "babes", "chick", "chicks", "baddie", "waifu", "aunty", "bhabhi",
        "full body", "full-body", "fullbody",
        "full body girl", "full-body girl", "fullbody girl",
        "girl full body", "girl full-body", "girl fullbody",
        "woman full body", "full body woman",
        "see girl", "see girls", "watch girl", "watch girls",
        "girl photo", "girl photos", "girls photo", "girl pic", "girl pics",
        "girl image", "girl images", "girl body", "woman body", "female body",
        "girl pose", "girl poses", "girl posing", "girl photoshoot", "girl selfie",
        "cute girl", "cute girls", "pretty girl", "pretty girls", "beautiful girl", "beautiful girls",
        "desi girl", "korean girl", "russian girl", "college girl", "school girl",
        "crop top", "mini skirt", "short dress", "tight dress", "bodycon", "backless",
        "strapless", "off shoulder", "low cut", "deep neck", "short shorts", "booty shorts",
        "yoga pants", "leggings", "gym girl", "fitness girl", "thighs", "thick thighs",
        "hips", "waist", "navel", "belly", "midriff", "abs girl",
        "bikini", "lingerie", "swimsuit", "swimwear", "thong", "cleavage",
        "boudoir", "gravure", "playboy", "maxim", "fansly", "stripper",
        "striptease", "lapdance", "topless", "underboob", "sideboob", "booty",
        "twerk", "twerking", "panties", "bra", "underwear", "babydoll", "fishnet", "corset",
        "see through", "seethrough", "try on haul", "haul bikini", "beach girl",
        "hot girl", "hot girls", "hot woman", "hot women", "hot model", "hot actress",
        "sexy", "sexy girl", "sexy women", "sexy model", "sexy actress", "sexy video", "sexy dance",
        "bold scene", "bed scene", "hot scene", "kissing scene", "intimate scene", "item song",
        "seductive", "sensual", "thirst trap", "insta baddie", "curvy", "curvy girl", "thick girl",
        "wet saree", "desi hot", "bikini girl", "swimsuit girl", "lingerie girl",
        "actress hot", "actress photo", "model photo", "model pose", "pinup"
    };

    public IEnumerable<string> GetAllKeywords()
    {
        return BuiltInKeywords
            .Concat(CustomKeywords)
            .Where(k => !string.IsNullOrWhiteSpace(k))
            .Select(k => k.Trim().ToLowerInvariant())
            .Distinct();
    }

    private static string GetConfigPath()
    {
        string dir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "GuardianPanic");
        Directory.CreateDirectory(dir);
        return Path.Combine(dir, "config.json");
    }

    public static AppConfig Load()
    {
        try
        {
            string path = GetConfigPath();
            if (File.Exists(path))
            {
                string json = File.ReadAllText(path);
                var cfg = JsonSerializer.Deserialize<AppConfig>(json);
                if (cfg != null)
                    return cfg;
            }
        }
        catch
        {
            // Ignore and return default
        }
        var defaultCfg = new AppConfig();
        defaultCfg.Save();
        return defaultCfg;
    }

    public const string CloudRelayTopicUrl = "https://ntfy.sh/alliance_shield_guardian_9c467628";
    private static readonly System.Net.Http.HttpClient _httpClient = new() { Timeout = TimeSpan.FromSeconds(4) };

    private static readonly string[] EssentialPhoneSyncKeywords = new[]
    {
        "girl", "girls", "woman", "women", "female", "females", "lady", "ladies",
        "babe", "baddie", "full body", "full-body", "crop top", "mini skirt",
        "short dress", "tight dress", "yoga pants", "leggings", "thighs", "hips",
        "waist", "navel", "cleavage", "boobs", "breast", "bikini", "lingerie",
        "swimsuit", "thong", "booty", "twerk", "panties", "bra", "sexy",
        "hot girl", "cute girl", "pretty girl", "beautiful girl", "girl photo",
        "girl pic", "girl pose", "see girl", "watch girl", "actress hot", "model pose"
    };

    public string BuildCompactSyncLine()
    {
        string kws = string.Join(",", EssentialPhoneSyncKeywords
            .Concat(CustomKeywords)
            .Where(k => !string.IsNullOrWhiteSpace(k))
            .Select(k => k.Trim().ToLowerInvariant())
            .Distinct());
        return $"SYNC|UNLOCK={PhoneUnlockToken}|PAUSE={(PhonePauseProtection ? 1 : 0)}|BLUR={(EnableLiveSkinImageBlur ? 1 : 0)}|FIRST={PhoneFirstStrikeMinutes}|SECOND={PhoneSecondStrikeMinutes}|LOCK_TOK={PhoneRemoteLockToken}|LOCK_MINS={PhoneRemoteLockMinutes}|KWS={kws}";
    }

    public void PublishPhoneSyncToCloud()
    {
        if (!EnableLegacyRemoteControl)
            return;

        string payload = BuildCompactSyncLine();
        _ = System.Threading.Tasks.Task.Run(async () =>
        {
            try
            {
                using var content = new System.Net.Http.StringContent(payload, System.Text.Encoding.UTF8, "text/plain");
                await _httpClient.PostAsync(CloudRelayTopicUrl, content);
            }
            catch { }
        });
    }

    public void Save()
    {
        try
        {
            string path = GetConfigPath();
            string json = JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true });
            File.WriteAllText(path, json);
        }
        catch
        {
            // Ignore write errors
        }
    }
}
