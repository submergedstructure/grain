const AUTOPLAY_STORAGE_KEY = "lemma.pronunciation.autoplay";
const EXPANDED_FROM_GLIMPSE_KEY = "lemma.pronunciation.expandedFromGlimpse";
const PREVIEW_STORAGE_KEY = "lemma.study.preview.v1";
const EXPANDED_TTL_MS = 15000;

if (!window.__lemmaAudioControllerInitialized) {
  window.__lemmaAudioControllerInitialized = true;

  const audio = new Audio();
  audio.preload = "none";

  let memoryAutoplay = true;
  let activeButton = null;
  let activeOrigin = null;
  let playToken = 0;
  let lastAutoplayedPageSlug = null;
  let lastStudyCardKey = null;
  let lastAutoplayedStudyCardKey = null;
  let activeModalSlug = null;
  let pendingModalSlug = null;
  let skipModalAutoplaySlug = null;

  const readAutoplayPreference = () => {
    try {
      const stored = window.localStorage.getItem(AUTOPLAY_STORAGE_KEY);
      if (stored === "false") return false;
      if (stored === "true") return true;
      return memoryAutoplay;
    } catch {
      return memoryAutoplay;
    }
  };

  const syncToggleElement = (el, enabled) => {
    if (!el) return;
    if (enabled) {
      if (!el.hasAttribute("checked")) el.setAttribute("checked", "");
    } else if (el.hasAttribute("checked")) {
      el.removeAttribute("checked");
    }
    if ("checked" in el && Boolean(el.checked) !== enabled) {
      el.checked = enabled;
    }
  };

  const syncAllAutoplayToggles = () => {
    const enabled = readAutoplayPreference();
    document.querySelectorAll("[data-lemma-autoplay-toggle]").forEach((el) => {
      syncToggleElement(el, enabled);
    });
  };

  const writeAutoplayPreference = (enabled) => {
    memoryAutoplay = Boolean(enabled);
    try {
      window.localStorage.setItem(
        AUTOPLAY_STORAGE_KEY,
        memoryAutoplay ? "true" : "false",
      );
    } catch {
      // Storage unavailable (e.g. private browsing); fall back to in-memory preference.
    }
    syncAllAutoplayToggles();
  };

  const clearActiveButton = () => {
    if (activeButton) {
      activeButton.dataset.audioState = "idle";
      activeButton.setAttribute("aria-pressed", "false");
    }
    activeButton = null;
    activeOrigin = null;
  };

  const stopPlayback = () => {
    playToken += 1;
    try {
      audio.pause();
      audio.currentTime = 0;
    } catch {
      // Ignore media state errors when resetting an uninitialized element.
    }
    clearActiveButton();
  };

  const stopStudyPlayback = () => {
    if (activeOrigin === "study" || activeOrigin === "study-history") {
      stopPlayback();
    }
  };

  window.__lemmaAudioController = {
    stopPlayback,
    stopStudyPlayback,
  };

  const playClip = ({ src, button = null, origin = "list" }) => {
    if (!src) return;
    stopPlayback();
    const token = ++playToken;
    activeOrigin = origin;
    if (button) {
      activeButton = button;
      button.dataset.audioState = "playing";
      button.setAttribute("aria-pressed", "true");
    }
    audio.src = src;
    try {
      audio.currentTime = 0;
    } catch {
      // Ignore if media is not yet seekable.
    }
    let promise;
    try {
      promise = audio.play();
    } catch {
      if (token === playToken) clearActiveButton();
      return;
    }
    if (promise && typeof promise.then === "function") {
      promise.catch(() => {
        if (token === playToken) clearActiveButton();
      });
    }
  };

  const markExpandedFromGlimpse = (slug) => {
    if (!slug) return;
    try {
      window.sessionStorage.setItem(
        EXPANDED_FROM_GLIMPSE_KEY,
        JSON.stringify({ slug, ts: Date.now() }),
      );
    } catch {
      // Ignore storage failures.
    }
  };

  const consumeExpandedFromGlimpse = (slug) => {
    if (!slug) return false;
    try {
      const raw = window.sessionStorage.getItem(EXPANDED_FROM_GLIMPSE_KEY);
      if (!raw) return false;
      window.sessionStorage.removeItem(EXPANDED_FROM_GLIMPSE_KEY);
      const parsed = JSON.parse(raw);
      return (
        parsed &&
        parsed.slug === slug &&
        typeof parsed.ts === "number" &&
        Date.now() - parsed.ts <= EXPANDED_TTL_MS
      );
    } catch {
      return false;
    }
  };

  const modalIsOpen = (modal) => {
    if (!modal) return false;
    if (modal.isOpen) return true;
    if (modal.hasAttribute("open")) return true;
    const dialog = modal.shadowRoot?.querySelector("dialog");
    return Boolean(dialog && (dialog.open || dialog.matches(":modal")));
  };

  const checkPageAutoplay = () => {
    const article = document.querySelector("main#app #lemma-profile[data-lemma-slug]");
    if (!article) {
      lastAutoplayedPageSlug = null;
      return;
    }
    const slug = article.dataset.lemmaSlug;
    if (!slug || slug === lastAutoplayedPageSlug) return;
    lastAutoplayedPageSlug = slug;

    if (consumeExpandedFromGlimpse(slug)) return;
    if (!readAutoplayPreference()) return;

    const src = article.dataset.lemmaAutoplaySrc;
    if (!src) return;

    const button = article.querySelector("[data-lemma-audio-play]");
    playClip({ src, button, origin: "page" });
  };

  const isElementVisible = (el) => {
    if (!el || el.hidden) return false;
    const style = window.getComputedStyle(el);
    return style.display !== "none" && style.visibility !== "hidden";
  };

  const hasPendingMigration = () => {
    const app = document.querySelector("main#app[data-study-mode='authenticated']");
    if (!app) return false;
    const doneEl = document.getElementById("study-migration-done-flag");
    if (doneEl && doneEl.textContent.trim() === "true") return false;
    try {
      const raw = window.localStorage.getItem(PREVIEW_STORAGE_KEY);
      if (!raw) return false;
      const parsed = JSON.parse(raw);
      return Boolean(
        parsed &&
          ((Array.isArray(parsed.reviews) && parsed.reviews.length > 0) ||
            (Array.isArray(parsed.knownSlugs) && parsed.knownSlugs.length > 0) ||
            parsed.recallDirectionChosen === true),
      );
    } catch {
      return false;
    }
  };

  const checkStudyCardAutoplay = () => {
    const card = document.querySelector("main#app #study-card[data-study-card-key]");
    if (!card) {
      stopStudyPlayback();
      lastStudyCardKey = null;
      lastAutoplayedStudyCardKey = null;
      return;
    }
    if (card.dataset.previewPending === "true" || hasPendingMigration()) return;
    const key = card.dataset.studyCardKey;
    if (!key) return;

    if (key !== lastStudyCardKey) {
      lastStudyCardKey = key;
      stopStudyPlayback();
    }

    if (key === lastAutoplayedStudyCardKey) return;

    const autoplayOn = card.dataset.studyAutoplayOn || "front";
    if (autoplayOn === "reveal") {
      const back = card.querySelector("#study-card-back");
      if (!isElementVisible(back)) return;
    }

    lastAutoplayedStudyCardKey = key;

    if (!readAutoplayPreference()) return;

    const src = card.dataset.lemmaAutoplaySrc;
    if (!src) return;

    const button = card.querySelector("[data-lemma-audio-play]");
    playClip({ src, button, origin: "study" });
  };

  const checkModalAutoplay = () => {
    const panel = document.querySelector("#lemma-glance-panel[data-lemma-slug]");
    const modal = panel?.closest("sb-modal") || document.querySelector("sb-modal.lemma-glance-modal");
    if (!modalIsOpen(modal) || !panel) return;

    const mode = panel.dataset.glanceMode;
    const slug = panel.dataset.lemmaSlug;
    if (!slug || (mode !== "glance" && mode !== "full")) return;

    if (pendingModalSlug && slug !== pendingModalSlug) return;
    if (pendingModalSlug === slug) pendingModalSlug = null;

    if (slug === activeModalSlug) return;
    activeModalSlug = slug;

    if (skipModalAutoplaySlug === slug) {
      skipModalAutoplaySlug = null;
      return;
    }
    skipModalAutoplaySlug = null;

    if (!readAutoplayPreference()) return;

    const src = panel.dataset.lemmaAutoplaySrc;
    if (!src) return;

    const button = panel.querySelector("[data-lemma-audio-play]");
    playClip({ src, button, origin: "modal" });
  };

  const reconcile = () => {
    syncAllAutoplayToggles();
    checkPageAutoplay();
    checkStudyCardAutoplay();
    checkModalAutoplay();
  };

  audio.addEventListener("ended", () => {
    clearActiveButton();
  });

  audio.addEventListener("error", () => {
    clearActiveButton();
  });

  document.addEventListener(
    "click",
    (evt) => {
      const glanceTrigger = evt.target?.closest?.("[data-lemma-glance-trigger]");
      if (glanceTrigger) {
        pendingModalSlug = glanceTrigger.getAttribute("data-lemma-glance-trigger");
        skipModalAutoplaySlug = glanceTrigger.getAttribute("data-lemma-skip-modal-autoplay");
        return;
      }

      const expandLink = evt.target?.closest?.("[data-lemma-expand-from-glimpse]");
      if (expandLink) {
        markExpandedFromGlimpse(expandLink.getAttribute("data-lemma-expand-from-glimpse"));
      }
    },
    true,
  );

  document.addEventListener("click", (evt) => {
    const playBtn = evt.target?.closest?.("[data-lemma-audio-play]");
    if (playBtn) {
      evt.preventDefault();
      evt.stopPropagation();
      const src = playBtn.dataset.lemmaAudioSrc;
      const origin = playBtn.closest("#lemma-glance-panel")
        ? "modal"
        : playBtn.closest("#study-card")
          ? "study"
          : playBtn.closest("[data-study-history-card]")
            ? "study-history"
            : playBtn.closest("#lemma-profile")
              ? "page"
              : "list";
      playClip({ src, button: playBtn, origin });
    }
  });

  document.addEventListener("sb-change", (evt) => {
    const toggle = evt.target;
    if (!toggle?.matches?.("[data-lemma-autoplay-toggle]")) return;
    const next =
      typeof evt.detail?.checked === "boolean"
        ? evt.detail.checked
        : Boolean(toggle.checked);
    writeAutoplayPreference(next);
  });

  document.addEventListener("sb-open", (evt) => {
    if (!evt.target?.matches?.("sb-modal.lemma-glance-modal")) return;
    checkModalAutoplay();
  });

  document.addEventListener("sb-close", (evt) => {
    if (!evt.target?.matches?.("sb-modal.lemma-glance-modal")) return;
    if (activeOrigin === "modal") stopPlayback();
    activeModalSlug = null;
    pendingModalSlug = null;
    skipModalAutoplaySlug = null;
  });

  window.addEventListener("storage", (evt) => {
    if (evt.key === AUTOPLAY_STORAGE_KEY) syncAllAutoplayToggles();
  });

  const startObserver = () => {
    if (!document.body) return;
    const observer = new MutationObserver(() => {
      reconcile();
    });
    observer.observe(document.body, {
      childList: true,
      subtree: true,
      characterData: true,
      attributes: true,
      attributeFilter: [
        "data-lemma-slug",
        "data-glance-mode",
        "data-lemma-autoplay-src",
        "data-study-card-key",
        "data-study-autoplay-on",
        "data-preview-pending",
        "style",
        "hidden",
      ],
    });
    reconcile();
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startObserver, { once: true });
  } else {
    startObserver();
  }

  if (typeof customElements?.whenDefined === "function") {
    customElements.whenDefined("sb-toggle").then(() => {
      syncAllAutoplayToggles();
    });
  }
}
