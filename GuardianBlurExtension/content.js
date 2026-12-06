(function () {
  'use strict';

  const PROCESSED_ATTR = 'data-guardian-scan';
  const BLURRED_ATTR = 'data-guardian-blurred';

  // Inject clean CSS for blurred images (blurs ONLY the specific <img> element, never the whole screen)
  const style = document.createElement('style');
  style.textContent = `
    img[${BLURRED_ATTR}="true"] {
      filter: blur(24px) brightness(0.28) contrast(0.85) !important;
      transition: filter 0.15s ease !important;
    }
  `;
  (document.head || document.documentElement).appendChild(style);

  const REVEALING_ALT_KEYWORDS = [
    'bikini', 'lingerie', 'swimsuit', 'swimwear', 'crop top', 'croptop',
    'mini skirt', 'miniskirt', 'short skirt', 'booty shorts', 'short dress',
    'bodycon', 'backless', 'strapless', 'tube top', 'halter top', 'cleavage',
    'topless', 'underboob', 'sideboob', 'thong', 'panties', 'corset',
    'fishnet', 'see through', 'seethrough', 'boudoir', 'gravure',
    'hot girl', 'sexy girl', 'curvy girl', 'thick girl', 'thirst trap',
    'insta baddie', 'glute', 'leggings', 'yoga pants', 'tight dress',
    'wet saree', 'navel', 'belly dance', 'twerk'
  ];

  const offscreenCanvas = document.createElement('canvas');
  const CW = 72;
  const CH = 96;
  offscreenCanvas.width = CW;
  offscreenCanvas.height = CH;
  const ctx = offscreenCanvas.getContext('2d', { willReadFrequently: true });

  function isSkinPixel(r, g, b) {
    // Reject white/light-gray/beige studio walls and dark shadows
    if (r < 60 || (r > 235 && g > 228 && b > 220)) return false;
    if (r <= g || r <= b || (r - b) < 15) return false;

    const max = Math.max(r, g, b);
    const min = Math.min(r, g, b);
    const sat = max === 0 ? 0 : ((max - min) / max) * 255;
    if (sat < 26 || sat > 182) return false;

    // YCrCb conversion
    const cr = 128 + 0.5 * r - 0.418688 * g - 0.081312 * b;
    const cb = 128 - 0.168736 * r - 0.331264 * g + 0.5 * b;
    return cr >= 133 && cr <= 177 && cb >= 78 && cb <= 131;
  }

  function isHairPixel(r, g, b) {
    const max = Math.max(r, g, b);
    // Dark black, dark brown, or medium brown hair tones
    if (max >= 10 && max <= 95) {
      return r >= b - 8;
    }
    return false;
  }

  /**
   * 4-Zone Anatomical Body-Plot Scanner:
   * Zone 1 (0% - 28% Y): Head & Hair Framing
   * Zone 2 (26% - 46% Y): Shoulders / Upper Chest / Cleavage
   * Zone 3 (44% - 62% Y): Midriff / Belly / Crop-Top Waist
   * Zone 4 (60% - 94% Y): Thighs / Bare Legs (Mini Skirt / Shorts / Swimsuit)
   *
   * Returns true ONLY if the image shows a figure with:
   *  - Exposed Upper Chest/Shoulders (Zone 2), OR
   *  - Exposed Midriff/Belly (Zone 3), OR
   *  - Exposed Bare Legs/Thighs (Zone 4)
   * While leaving isolated faces/headshots and modest full clothing unblurred!
   */
  function analyzeImagePixels(imgEl) {
    return new Promise((resolve) => {
      const src = imgEl.currentSrc || imgEl.src;
      if (!src || src.startsWith('data:image/svg')) {
        resolve(false);
        return;
      }

      const probe = new Image();
      probe.crossOrigin = 'anonymous';
      probe.onload = function () {
        try {
          ctx.clearRect(0, 0, CW, CH);
          ctx.drawImage(probe, 0, 0, CW, CH);
          const data = ctx.getImageData(0, 0, CW, CH).data;

          let zone1HeadSkin = 0;
          let zone1Hair = 0;
          let zone2ChestShouldersSkin = 0;
          let zone3MidriffSkin = 0;
          let zone4LegsSkin = 0;

          // Track vertical leg continuity in Zone 4
          let legRowsWithSkin = 0;
          let midriffRowsWithSkin = 0;
          let chestRowsWithSkin = 0;

          for (let y = 0; y < CH; y++) {
            const yf = y / CH;
            let rowSkin = 0;
            let centerRowSkin = 0;

            for (let x = 4; x < CW - 4; x++) {
              const idx = (y * CW + x) * 4;
              const a = data[idx + 3];
              if (a < 128) continue;

              const r = data[idx];
              const g = data[idx + 1];
              const b = data[idx + 2];

              const skin = isSkinPixel(r, g, b);
              const inCenterColumn = x >= CW * 0.22 && x <= CW * 0.78;

              if (yf <= 0.30) {
                if (skin && inCenterColumn) zone1HeadSkin++;
                if (isHairPixel(r, g, b) && x >= CW * 0.15 && x <= CW * 0.85) zone1Hair++;
              } else if (yf > 0.26 && yf <= 0.46) {
                if (skin && inCenterColumn) {
                  zone2ChestShouldersSkin++;
                  rowSkin++;
                  if (x >= CW * 0.30 && x <= CW * 0.70) centerRowSkin++;
                }
              } else if (yf > 0.44 && yf <= 0.63) {
                if (skin && inCenterColumn) {
                  zone3MidriffSkin++;
                  if (x >= CW * 0.30 && x <= CW * 0.70) centerRowSkin++;
                }
              } else if (yf > 0.60 && yf <= 0.94) {
                if (skin && inCenterColumn) {
                  zone4LegsSkin++;
                  rowSkin++;
                }
              }
            }

            if (yf > 0.26 && yf <= 0.46 && centerRowSkin >= 5) chestRowsWithSkin++;
            if (yf > 0.44 && yf <= 0.63 && centerRowSkin >= 4) midriffRowsWithSkin++;
            if (yf > 0.60 && yf <= 0.94 && rowSkin >= 3) legRowsWithSkin++;
          }

          const hasHeadAndHair = zone1Hair >= 38 && (zone1HeadSkin >= 8 || zone2ChestShouldersSkin >= 20);
          if (!hasHeadAndHair && zone2ChestShouldersSkin < 65) {
            resolve(false);
            return;
          }

          // 1. Bare Chest / Shoulders / Cleavage / Strapless Top:
          const hasRevealingTop = zone2ChestShouldersSkin >= 52 && chestRowsWithSkin >= 5;

          // 2. Bare Midriff / Crop-Top Belly:
          const hasBareMidriff = zone3MidriffSkin >= 28 && midriffRowsWithSkin >= 4;

          // 3. Bare Thighs / Legs (Mini Skirt, Shorts, Short Dress, Bikini):
          const hasBareLegs = zone4LegsSkin >= 42 && legRowsWithSkin >= 8;

          resolve(hasRevealingTop || hasBareMidriff || hasBareLegs);
        } catch (err) {
          resolve(false);
        }
      };
      probe.onerror = function () {
        resolve(false);
      };
      probe.src = src;
    });
  }

  function hasRevealingMetadata(img) {
    const alt = (img.getAttribute('alt') || '').toLowerCase();
    const title = (img.getAttribute('title') || '').toLowerCase();
    const combined = alt + ' ' + title;
    if (combined.length < 3) return false;
    for (let i = 0; i < REVEALING_ALT_KEYWORDS.length; i++) {
      if (combined.includes(REVEALING_ALT_KEYWORDS[i])) {
        return true;
      }
    }
    return false;
  }

  async function inspectImage(img) {
    if (!img || img.getAttribute(PROCESSED_ATTR) === (img.currentSrc || img.src)) return;

    const rect = img.getBoundingClientRect();
    if (rect.width > 0 && (rect.width < 45 || rect.height < 55)) return;

    const src = img.currentSrc || img.src;
    if (!src) return;
    img.setAttribute(PROCESSED_ATTR, src);

    if (hasRevealingMetadata(img)) {
      img.setAttribute(BLURRED_ATTR, 'true');
      return;
    }

    const shouldBlur = await analyzeImagePixels(img);
    if (shouldBlur) {
      img.setAttribute(BLURRED_ATTR, 'true');
    } else {
      img.removeAttribute(BLURRED_ATTR);
    }
  }

  function scanAllImages() {
    const imgs = document.querySelectorAll('img');
    for (let i = 0; i < imgs.length; i++) {
      inspectImage(imgs[i]);
    }
  }

  const observer = new MutationObserver((mutations) => {
    for (const m of mutations) {
      if (m.type === 'childList') {
        for (const node of m.addedNodes) {
          if (node.nodeType === 1) {
            if (node.tagName === 'IMG') {
              inspectImage(node);
            } else if (node.querySelectorAll) {
              const nested = node.querySelectorAll('img');
              for (let i = 0; i < nested.length; i++) inspectImage(nested[i]);
            }
          }
        }
      } else if (m.type === 'attributes' && m.target.tagName === 'IMG') {
        inspectImage(m.target);
      }
    }
  });

  if (document.documentElement) {
    observer.observe(document.documentElement, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['src', 'srcset', 'alt']
    });
  }

  window.addEventListener('DOMContentLoaded', scanAllImages);
  window.addEventListener('scroll', () => {
    clearTimeout(window.__guardianScrollTimer);
    window.__guardianScrollTimer = setTimeout(scanAllImages, 180);
  }, { passive: true });

  setInterval(scanAllImages, 1200);
})();
