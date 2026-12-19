const PREVIEW_STORAGE_KEY = "lemma.study.preview.v1";
const PREVIEW_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_REVIEWS = 200;
const VALID_DIRECTIONS = new Set(["pl-to-en", "en-to-pl"]);
const VALID_RECALL_MODES = new Set(["pl-to-en", "en-to-pl", "both"]);
const VALID_RATINGS = new Set(["again", "hard", "good", "easy"]);

if (!window.__lemmaStudyPreviewInitialized) {
  window.__lemmaStudyPreviewInitialized = true;

  let memoryState = null;
  let lastRequestedSyncSignature = null;
  let syncedStorageSignature = null;
  let migrationDispatchedSignature = null;

  const defaultState = () => ({
    version: 1,
    updatedAtMs: 0,
    recallDirection: "pl-to-en",
    recallDirectionChosen: false,
    expandCardBackDetails: false,
    expandCardBackDetailsChosen: false,
    knownSlugs: [],
    reviews: [],
    extraNewDay: null,
    extraNewAllowance: 0,
  });

  const getTimezone = () => {
    try {
      return Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC";
    } catch {
      return "UTC";
    }
  };

  const todayLocalKey = () => {
    try {
      const parts = new Intl.DateTimeFormat("en-CA", {
        timeZone: getTimezone(),
        year: "numeric",
        month: "2-digit",
        day: "2-digit",
      }).formatToParts(new Date());
      const y = parts.find((p) => p.type === "year")?.value;
      const m = parts.find((p) => p.type === "month")?.value;
      const d = parts.find((p) => p.type === "day")?.value;
      if (y && m && d) return `${y}-${m}-${d}`;
    } catch {
      // Fallback to UTC date below.
    }
    return new Date().toISOString().slice(0, 10);
  };

  const sanitizeState = (raw) => {
    if (!raw || typeof raw !== "object") return defaultState();
    const updatedAtMs =
      typeof raw.updatedAtMs === "number" && Number.isFinite(raw.updatedAtMs)
        ? raw.updatedAtMs
        : 0;
    if (updatedAtMs > 0 && Date.now() - updatedAtMs > PREVIEW_TTL_MS) {
      return defaultState();
    }
    const recallDirection = VALID_RECALL_MODES.has(raw.recallDirection)
      ? raw.recallDirection
      : "pl-to-en";
    const recallDirectionChosen = Boolean(raw.recallDirectionChosen);
    const expandCardBackDetails = Boolean(raw.expandCardBackDetails);
    const expandCardBackDetailsChosen = Boolean(raw.expandCardBackDetailsChosen);
    const knownSlugs = Array.isArray(raw.knownSlugs)
      ? Array.from(
          new Set(
            raw.knownSlugs.filter(
              (s) => typeof s === "string" && s.length > 0 && s.length <= 120,
            ),
          ),
        ).slice(0, MAX_REVIEWS)
      : [];
    const reviews = Array.isArray(raw.reviews)
      ? raw.reviews
          .filter(
            (r) =>
              r &&
              typeof r === "object" &&
              typeof r.slug === "string" &&
              r.slug.length > 0 &&
              r.slug.length <= 120 &&
              VALID_DIRECTIONS.has(r.direction) &&
              VALID_RATINGS.has(r.rating) &&
              typeof r["reviewed-at-ms"] === "number" &&
              Number.isFinite(r["reviewed-at-ms"]),
          )
          .slice(-MAX_REVIEWS)
          .map((r) => ({
            slug: r.slug,
            direction: r.direction,
            rating: r.rating,
            "reviewed-at-ms": Math.trunc(r["reviewed-at-ms"]),
          }))
      : [];
    const today = todayLocalKey();
    const extraNewDay =
      typeof raw.extraNewDay === "string" && raw.extraNewDay === today
        ? raw.extraNewDay
        : null;
    const extraNewAllowance =
      extraNewDay &&
      typeof raw.extraNewAllowance === "number" &&
      Number.isFinite(raw.extraNewAllowance) &&
      raw.extraNewAllowance > 0
        ? Math.min(MAX_REVIEWS, Math.trunc(raw.extraNewAllowance))
        : 0;
    return {
      version: 1,
      updatedAtMs,
      recallDirection,
      recallDirectionChosen,
      expandCardBackDetails,
      expandCardBackDetailsChosen,
      knownSlugs,
      reviews,
      extraNewDay,
      extraNewAllowance,
    };
  };

  const removeStoredKey = () => {
    memoryState = null;
    try {
      window.localStorage.removeItem(PREVIEW_STORAGE_KEY);
    } catch {
      // Ignore storage failures in private browsing.
    }
  };

  const readState = () => {
    try {
      const raw = window.localStorage.getItem(PREVIEW_STORAGE_KEY);
      if (!raw) {
        return memoryState ? sanitizeState(memoryState) : defaultState();
      }
      const parsed = JSON.parse(raw);
      if (
        parsed &&
        typeof parsed.updatedAtMs === "number" &&
        Date.now() - parsed.updatedAtMs > PREVIEW_TTL_MS
      ) {
        removeStoredKey();
        return defaultState();
      }
      return sanitizeState(parsed);
    } catch {
      removeStoredKey();
      return defaultState();
    }
  };

  const hasMigratableState = (state) =>
    state.reviews.length > 0 ||
    state.knownSlugs.length > 0 ||
    state.recallDirectionChosen === true ||
    state.expandCardBackDetailsChosen === true;

  const hasAnyActivity = (state) =>
    hasMigratableState(state) || state.extraNewAllowance > 0;

  const writeState = (next) => {
    const clean = sanitizeState({
      ...next,
      version: 1,
      updatedAtMs: Date.now(),
    });
    if (!hasAnyActivity(clean)) {
      removeStoredKey();
      return defaultState();
    }
    memoryState = clean;
    try {
      window.localStorage.setItem(PREVIEW_STORAGE_KEY, JSON.stringify(clean));
    } catch {
      // Fall back to in-memory state when localStorage is unavailable.
    }
    return clean;
  };

  const getRawSignature = () => {
    try {
      return window.localStorage.getItem(PREVIEW_STORAGE_KEY) || "";
    } catch {
      return memoryState ? JSON.stringify(memoryState) : "";
    }
  };

  const api = {
    storageKey: PREVIEW_STORAGE_KEY,
    readState,
    hasPendingActivity: () => hasAnyActivity(readState()),
    hasMigratableActivity: () => hasMigratableState(readState()),
    getReviews: () => readState().reviews,
    getKnownSlugs: () => readState().knownSlugs,
    getRecallDirection: () => readState().recallDirection,
    isRecallDirectionChosen: () => Boolean(readState().recallDirectionChosen),
    getExpandCardBackDetails: () => Boolean(readState().expandCardBackDetails),
    isExpandCardBackDetailsChosen: () => Boolean(readState().expandCardBackDetailsChosen),
    getExtraNew: () => readState().extraNewAllowance,
    getTimezone,
    recordReview: (slug, direction, rating) => {
      if (
        typeof slug !== "string" ||
        !slug ||
        !VALID_DIRECTIONS.has(direction) ||
        !VALID_RATINGS.has(rating)
      ) {
        return readState();
      }
      const state = readState();
      const nextReviews = state.reviews.concat([
        {
          slug,
          direction,
          rating,
          "reviewed-at-ms": Date.now(),
        },
      ]);
      const saved = writeState({
        ...state,
        reviews: nextReviews.slice(-MAX_REVIEWS),
      });
      syncedStorageSignature = getRawSignature();
      lastRequestedSyncSignature = syncedStorageSignature;
      return saved;
    },
    setKnown: (slug, known) => {
      if (typeof slug !== "string" || !slug) return readState();
      const state = readState();
      const set = new Set(state.knownSlugs);
      if (known) set.add(slug);
      else set.delete(slug);
      const saved = writeState({
        ...state,
        knownSlugs: Array.from(set),
      });
      syncedStorageSignature = getRawSignature();
      lastRequestedSyncSignature = syncedStorageSignature;
      return saved;
    },
    setRecallDirection: (mode) => {
      if (!VALID_RECALL_MODES.has(mode)) return readState();
      const state = readState();
      const saved = writeState({
        ...state,
        recallDirection: mode,
        recallDirectionChosen: true,
      });
      syncedStorageSignature = getRawSignature();
      lastRequestedSyncSignature = syncedStorageSignature;
      return saved;
    },
    setExpandCardBackDetails: (expanded) => {
      const state = readState();
      const saved = writeState({
        ...state,
        expandCardBackDetails: Boolean(expanded),
        expandCardBackDetailsChosen: true,
      });
      syncedStorageSignature = getRawSignature();
      lastRequestedSyncSignature = syncedStorageSignature;
      return saved;
    },
    addExtraNew: (batchSize) => {
      const amount = Math.max(1, Math.trunc(Number(batchSize) || 5));
      const state = readState();
      const saved = writeState({
        ...state,
        extraNewDay: todayLocalKey(),
        extraNewAllowance: Math.min(MAX_REVIEWS, state.extraNewAllowance + amount),
      });
      syncedStorageSignature = getRawSignature();
      lastRequestedSyncSignature = syncedStorageSignature;
      return saved;
    },
    clear: () => {
      removeStoredKey();
      syncedStorageSignature = null;
      lastRequestedSyncSignature = null;
    },
  };

  window.__lemmaStudyPreview = api;

  const syncDirectionSelect = () => {
    const select = document.getElementById("preview-recall-direction");
    if (!select) return;
    const active = select.dataset.activeDirection;
    if (active && select.value !== active) {
      select.value = active;
    }
  };

  const reconcile = () => {
    syncDirectionSelect();
    const app = document.querySelector("main#app[data-study-mode]");
    if (!app) return;

    const mode = app.dataset.studyMode;

    if (mode === "preview") {
      migrationDispatchedSignature = null;
      const state = readState();
      if (hasAnyActivity(state)) {
        const sig = getRawSignature();
        if (app.dataset.previewSynced === "true" && lastRequestedSyncSignature === sig) {
          syncedStorageSignature = sig;
          return;
        }
        if (app.dataset.previewSynced !== "true" || syncedStorageSignature !== sig) {
          if (lastRequestedSyncSignature !== sig) {
            const btn = document.getElementById("preview-sync-btn");
            if (btn) {
              lastRequestedSyncSignature = sig;
              btn.click();
            }
          }
        }
      } else {
        lastRequestedSyncSignature = null;
        syncedStorageSignature = null;
        const card = document.querySelector("main#app #study-card[data-preview-pending='true']");
        if (card) {
          card.removeAttribute("data-preview-pending");
        }
      }
      return;
    }

    if (mode === "authenticated") {
      const doneEl = document.getElementById("study-migration-done-flag");
      const migrationDone = doneEl && doneEl.textContent.trim() === "true";
      if (migrationDone) {
        if (hasAnyActivity(readState())) {
          api.clear();
        }
        return;
      }

      const state = readState();
      if (hasMigratableState(state)) {
        const sig = getRawSignature();
        if (migrationDispatchedSignature !== sig) {
          const btn = document.getElementById("preview-migrate-btn");
          if (btn) {
            migrationDispatchedSignature = sig;
            btn.click();
          }
        }
      } else if (hasAnyActivity(state)) {
        api.clear();
      }
    }
  };

  window.addEventListener("storage", (evt) => {
    if (evt.key === PREVIEW_STORAGE_KEY || evt.key === null) {
      lastRequestedSyncSignature = null;
      syncedStorageSignature = null;
      if (!api.hasMigratableActivity()) {
        migrationDispatchedSignature = null;
      }
      reconcile();
    }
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
        "data-study-mode",
        "data-preview-synced",
        "data-active-direction",
        "data-preview-pending",
      ],
    });
    reconcile();
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startObserver, { once: true });
  } else {
    startObserver();
  }
}
