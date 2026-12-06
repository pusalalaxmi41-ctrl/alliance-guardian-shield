// Alliance Guardian Real-Time Skin & Revealing Image/Video Blur Shield
(function () {
  const SUSPICIOUS_WORDS = [
    "bikini", "lingerie", "swimsuit", "underwear", "bra", "thong", "cleavage",
    "topless", "nude", "naked", "sexy", "hot girl", "hot model", "babe", "nsfw",
    "onlyfans", "curvy", "booty", "twerk", "gravure", "ecchi", "hentai", "waifu",
    "pinup", "playboy", "boudoir", "undress", "shirtless", "skimp", "revealing"
  ];

  const HARD_LOCK_WORDS = [
    "pornhub", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "spankbang",
    "russian sex", "hentai", "xxx", "porn"
  ];

  // Inject CSS for instant blur transition & badge
  const style = document.createElement("style");
  style.textContent = `
    .guardian-blurred-media {
      filter: blur(28px) grayscale(75%) brightness(0.6) !important;
      transition: filter 0.15s ease !important;
      pointer-events: none !important;
    }
  `;
  (document.head || document.documentElement).appendChild(style);

  function checkPageUrlForHardLock() {
    const urlAndTitle = (window.location.href + " " + document.title).toLowerCase();
    for (const kw of HARD_LOCK_WORDS) {
      if (urlAndTitle.includes(kw)) {
        fetch("http://localhost:7788/api/trigger?minutes=15&reason=" + encodeURIComponent("Browser Trigger Detected: " + kw), {
          method: "POST",
          mode: "no-cors"
        }).catch(() => {});
        document.documentElement.innerHTML = "<body style='background:#070A12;color:white;display:flex;align-items:center;justify-content:center;height:100vh;font-family:sans-serif;'><h1>🛡 Alliance Guardian Shield: Page Blocked & Locking System...</h1></body>";
        return;
      }
    }
  }

  function hasSuspiciousContext(el) {
    const alt = (el.getAttribute("alt") || "").toLowerCase();
    const title = (el.getAttribute("title") || "").toLowerCase();
    const src = (el.getAttribute("src") || el.currentSrc || "").toLowerCase();
    let parentText = "";
    if (el.parentElement) {
      parentText = (el.parentElement.getAttribute("aria-label") || el.parentElement.innerText || "").slice(0, 160).toLowerCase();
    }
    const combined = `${alt} ${title} ${src} ${parentText}`;
    return SUSPICIOUS_WORDS.some(w => combined.includes(w));
  }

  // Fast YCbCr + RGB human skin-tone pixel ratio analyzer
  function analyzeImageSkinRatio(img) {
    try {
      const w = 48;
      const h = 48;
      const canvas = document.createElement("canvas");
      canvas.width = w;
      canvas.height = h;
      const ctx = canvas.getContext("2d", { willReadFrequently: true });
      ctx.drawImage(img, 0, 0, w, h);
      const data = ctx.getImageData(0, 0, w, h).data;

      let skinPixels = 0;
      let centerSkinPixels = 0;
      let totalValid = 0;

      for (let y = 0; y < h; y++) {
        for (let x = 0; x < w; x++) {
          const idx = (y * w + x) * 4;
          const r = data[idx];
          const g = data[idx + 1];
          const b = data[idx + 2];
          const a = data[idx + 3];
          if (a < 120) continue;
          totalValid++;

          // RGB + YCbCr human skin cluster rule
          const isRgbSkin =
            r > 95 && g > 40 && b > 20 &&
            (Math.max(r, g, b) - Math.min(r, g, b)) > 15 &&
            Math.abs(r - g) > 15 && r > g && r > b;

          const cb = 128 - 0.168736 * r - 0.331264 * g + 0.5 * b;
          const cr = 128 + 0.5 * r - 0.418688 * g - 0.081312 * b;
          const isYCbCrSkin = (cr >= 135 && cr <= 180 && cb >= 85 && cb <= 135);

          if (isRgbSkin && isYCbCrSkin) {
            skinPixels++;
            if (x >= 10 && x <= 38 && y >= 8 && y <= 40) {
              centerSkinPixels++;
            }
          }
        }
      }

      if (totalValid < 100) return false;
      const totalRatio = skinPixels / totalValid;
      const centerRatio = centerSkinPixels / (28 * 32);

      // If more than 33% of the image or 42% of the center region is exposed skin tone, blur it!
      return totalRatio > 0.33 || centerRatio > 0.42;
    } catch (e) {
      // Cross-origin canvas taint fallback: rely on context keywords
      return false;
    }
  }

  function processImage(img) {
    if (img.dataset.guardianChecked === "1") return;

    // Ignore tiny icons/avatars under 64px
    const width = img.naturalWidth || img.width || img.clientWidth || 0;
    const height = img.naturalHeight || img.height || img.clientHeight || 0;
    if (width > 0 && height > 0 && (width < 68 || height < 68)) {
      img.dataset.guardianChecked = "1";
      return;
    }

    if (hasSuspiciousContext(img)) {
      img.classList.add("guardian-blurred-media");
      img.dataset.guardianChecked = "1";
      return;
    }

    if (img.complete && img.naturalWidth > 68) {
      img.dataset.guardianChecked = "1";
      if (analyzeImageSkinRatio(img)) {
        img.classList.add("guardian-blurred-media");
      }
    } else if (!img.dataset.guardianListener) {
      img.dataset.guardianListener = "1";
      img.addEventListener("load", () => processImage(img), { once: true });
    }
  }

  function processVideo(video) {
    if (video.dataset.guardianChecked === "1") return;
    if (hasSuspiciousContext(video)) {
      video.classList.add("guardian-blurred-media");
      video.dataset.guardianChecked = "1";
    }
  }

  function scanDom() {
    checkPageUrlForHardLock();
    document.querySelectorAll("img").forEach(processImage);
    document.querySelectorAll("video").forEach(processVideo);
  }

  const observer = new MutationObserver(() => {
    scanDom();
  });

  if (document.documentElement) {
    observer.observe(document.documentElement, { childList: true, subtree: true });
  }
  window.addEventListener("DOMContentLoaded", scanDom);
  setInterval(scanDom, 1200);
})();
