const STORAGE_KEY = "lemma.reference.scrollRestore.v1";
const RESTORE_TTL_MS = 30 * 60 * 1000;
const PREFETCH_ROOT_MARGIN = "0px 0px 400px 0px";
const PREFETCH_MARGIN_PX = 400;
const LOAD_TIMEOUT_MS = 10000;
const DEFAULT_BATCH_SIZE = 50;
const STREAM_PATH = "/reference/__stream";

if (!window.__lemmaReferenceScrollInitialized) {
  window.__lemmaReferenceScrollInitialized = true;

  let loadState = "idle";
  let requestedLoaded = null;
  let requestedQuery = null;
  let abortController = null;
  let waitTimer = null;
  let restoreTimer = null;
  let lastObservedQuery = null;
  let pendingRestore = null;
  let initializedForLoad = false;
  let sseReady = false;
  let sentinelObserver = null;
  let observedSentinel = null;

  const getApp = () =>
    document.querySelector("main#app[data-reference-scroll='true']");

  const readMeta = (app) => {
    if (!app) return null;
    const total = Number(app.dataset.referenceTotal || 0);
    const loaded = Number(app.dataset.referenceLoaded || 0);
    const batchSize =
      Number(app.dataset.referenceBatchSize || DEFAULT_BATCH_SIZE) ||
      DEFAULT_BATCH_SIZE;
    const hasMore = app.dataset.referenceHasMore === "true";
    const nextLoaded = app.dataset.referenceNextLoaded
      ? Number(app.dataset.referenceNextLoaded)
      : null;
    return {
      query: app.dataset.referenceQuery ?? "",
      total: Number.isFinite(total) ? total : 0,
      loaded: Number.isFinite(loaded) ? loaded : 0,
      batchSize,
      hasMore,
      nextLoaded: Number.isFinite(nextLoaded) ? nextLoaded : null,
    };
  };

  const getDsNonce = () => {
    const signalsAttr = document.body?.getAttribute("data-signals");
    if (signalsAttr) {
      try {
        const parsed = JSON.parse(signalsAttr);
        if (typeof parsed?.dsNonce === "string" && parsed.dsNonce.length > 0) {
          return parsed.dsNonce;
        }
      } catch {
        // Fall through to data-init fallback.
      }
    }
    const initAttr = document.body?.getAttribute("data-init") || "";
    const match = initAttr.match(/[?&]dsNonce=([^&'")]+)/);
    return match ? decodeURIComponent(match[1]) : null;
  };

  const readStoredSnapshot = () => {
    try {
      const raw = window.sessionStorage.getItem(STORAGE_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (
        !parsed ||
        typeof parsed !== "object" ||
        typeof parsed.savedAtMs !== "number" ||
        Date.now() - parsed.savedAtMs > RESTORE_TTL_MS
      ) {
        window.sessionStorage.removeItem(STORAGE_KEY);
        return null;
      }
      return parsed;
    } catch {
      return null;
    }
  };

  const writeStoredSnapshot = (snapshot) => {
    try {
      window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify(snapshot));
    } catch {
      // Ignore storage errors in restricted browsing modes.
    }
  };

  const clearStoredSnapshot = () => {
    try {
      window.sessionStorage.removeItem(STORAGE_KEY);
    } catch {
      // Ignore storage errors in restricted browsing modes.
    }
  };

  const saveScrollSnapshot = (app) => {
    const meta = readMeta(app);
    if (!meta) return;
    writeStoredSnapshot({
      q: meta.query,
      loaded: Math.max(meta.batchSize, meta.loaded),
      scrollY: Math.max(0, Math.round(window.scrollY || 0)),
      restoreViaReturnLink: false,
      savedAtMs: Date.now(),
    });
  };

  const markReturnLinkIntent = () => {
    const saved = readStoredSnapshot();
    if (!saved) return;
    writeStoredSnapshot({
      ...saved,
      restoreViaReturnLink: true,
      savedAtMs: Date.now(),
    });
  };

  const navigationType = () => {
    try {
      const entry = window.performance?.getEntriesByType?.("navigation")?.[0];
      return entry?.type || "navigate";
    } catch {
      return "navigate";
    }
  };

  const setScrollRestorationMode = (mode) => {
    try {
      if ("scrollRestoration" in window.history) {
        window.history.scrollRestoration = mode;
      }
    } catch {
      // Ignore unsupported history mutation.
    }
  };

  const clearTimers = () => {
    if (waitTimer) {
      window.clearTimeout(waitTimer);
      waitTimer = null;
    }
    if (restoreTimer) {
      window.clearTimeout(restoreTimer);
      restoreTimer = null;
    }
  };

  const cancelInFlight = () => {
    if (abortController) {
      abortController.abort();
      abortController = null;
    }
    if (waitTimer) {
      window.clearTimeout(waitTimer);
      waitTimer = null;
    }
  };

  const syncUrlWithQuery = (query) => {
    if (window.location.pathname !== "/reference") return;
    try {
      const url = new URL(window.location.href);
      const beforeSearch = url.search;
      url.searchParams.delete("page");
      const trimmed = (query || "").trim();
      if (trimmed) {
        url.searchParams.set("q", trimmed);
      } else {
        url.searchParams.delete("q");
      }
      if (url.search !== beforeSearch) {
        window.history.replaceState(
          window.history.state,
          "",
          `${url.pathname}${url.search}${url.hash}`,
        );
      }
    } catch {
      // Ignore URL update errors.
    }
  };

  const syncFooterUi = (app) => {
    if (!app) return;
    const footer = app.querySelector("#lemma-infinite-footer");
    const loadingEl = app.querySelector("#lemma-infinite-loading");
    const errorEl = app.querySelector("#lemma-infinite-error");
    const isLoading = loadState === "loading";
    const isError = loadState === "error";
    if (footer) {
      footer.setAttribute("aria-busy", isLoading ? "true" : "false");
    }
    if (loadingEl) {
      loadingEl.hidden = !isLoading;
    }
    if (errorEl) {
      errorEl.hidden = !isError;
    }
  };

  const markLoadError = () => {
    if (waitTimer) {
      window.clearTimeout(waitTimer);
      waitTimer = null;
    }
    abortController = null;
    loadState = "error";
    syncFooterUi(getApp());
  };

  const requestBatch = async (targetLoaded, meta) => {
    const app = getApp();
    if (!app || !meta || loadState === "loading") return;
    const clampedTarget = Math.max(
      meta.batchSize,
      Math.min(meta.total > 0 ? meta.total : targetLoaded, targetLoaded),
    );
    if (clampedTarget <= meta.loaded && !pendingRestore) return;

    cancelInFlight();
    loadState = "loading";
    requestedLoaded = clampedTarget;
    requestedQuery = meta.query;
    const controller = new AbortController();
    abortController = controller;
    syncFooterUi(app);

    const payload = {
      q: meta.query,
      loaded: clampedTarget,
    };
    if (meta.batchSize && meta.batchSize !== DEFAULT_BATCH_SIZE) {
      payload["batch-size"] = meta.batchSize;
    }
    const dsNonce = getDsNonce();
    if (dsNonce) {
      payload.dsNonce = dsNonce;
    }

    try {
      const response = await window.fetch(STREAM_PATH, {
        method: "POST",
        credentials: "same-origin",
        headers: {
          "Content-Type": "application/json",
          Accept: "text/event-stream",
          "Datastar-Request": "true",
        },
        body: JSON.stringify({ payload }),
        signal: controller.signal,
      });

      if (controller.signal.aborted) return;
      if (!response.ok) {
        response.body?.cancel?.().catch(() => {});
        markLoadError();
        return;
      }

      response.body?.cancel?.().catch(() => {});
      if (controller.signal.aborted) return;

      const latestMeta = readMeta(getApp());
      if (
        latestMeta &&
        latestMeta.query === requestedQuery &&
        (latestMeta.loaded >= Math.min(requestedLoaded, latestMeta.total) ||
          !latestMeta.hasMore)
      ) {
        loadState = "idle";
        abortController = null;
        syncFooterUi(getApp());
        completeRestoreIfReady(getApp());
        return;
      }

      waitTimer = window.setTimeout(() => {
        if (loadState === "loading") {
          markLoadError();
        }
      }, LOAD_TIMEOUT_MS);
    } catch (err) {
      if (controller.signal.aborted || err?.name === "AbortError") return;
      markLoadError();
    }
  };

  const applyRestoredScroll = (targetY) => {
    const y = Math.max(0, Number(targetY) || 0);
    window.scrollTo(0, y);
    window.requestAnimationFrame(() => {
      window.scrollTo(0, y);
      window.requestAnimationFrame(() => {
        window.scrollTo(0, y);
        setScrollRestorationMode("auto");
      });
    });
  };

  const completeRestoreIfReady = (app) => {
    if (!pendingRestore || !app) return false;
    const meta = readMeta(app);
    if (!meta) return false;
    if (meta.query !== pendingRestore.q) {
      pendingRestore = null;
      setScrollRestorationMode("auto");
      return false;
    }
    const targetLoaded = Math.min(pendingRestore.loaded, meta.total);
    if (meta.loaded >= targetLoaded || !meta.hasMore) {
      const targetY = pendingRestore.scrollY;
      pendingRestore = null;
      applyRestoredScroll(targetY);
      return true;
    }
    return false;
  };

  const drivePendingRestore = (app) => {
    if (!pendingRestore || !app) return;
    if (completeRestoreIfReady(app)) return;
    if (loadState === "loading" || loadState === "error") return;

    const meta = readMeta(app);
    if (!meta) return;
    const targetLoaded = Math.min(pendingRestore.loaded, meta.total);
    if (targetLoaded <= meta.loaded) {
      completeRestoreIfReady(app);
      return;
    }

    if (!sseReady && !pendingRestore.waitedForSse) {
      pendingRestore.waitedForSse = true;
      restoreTimer = window.setTimeout(() => {
        restoreTimer = null;
        drivePendingRestore(getApp());
      }, 150);
      return;
    }

    if (pendingRestore.attempts < 3) {
      pendingRestore.attempts += 1;
      requestBatch(targetLoaded, meta);
    }
  };

  const initRestoreForPageLoad = (app) => {
    if (initializedForLoad || !app) return;
    initializedForLoad = true;
    const meta = readMeta(app);
    const saved = readStoredSnapshot();
    if (!saved || !meta) return;

    const nav = navigationType();
    const shouldRestore =
      (nav === "back_forward" || saved.restoreViaReturnLink === true) &&
      saved.q === meta.query;

    clearStoredSnapshot();

    if (!shouldRestore) return;

    setScrollRestorationMode("manual");
    pendingRestore = {
      q: saved.q,
      loaded: Math.max(meta.batchSize, Number(saved.loaded) || meta.batchSize),
      scrollY: Math.max(0, Number(saved.scrollY) || 0),
      attempts: 0,
      waitedForSse: false,
    };
    drivePendingRestore(app);
  };

  const maybeLoadFromSentinel = (app) => {
    if (!app || loadState !== "idle" || pendingRestore) return;
    const meta = readMeta(app);
    if (!meta || !meta.hasMore || !meta.nextLoaded) return;
    const sentinel = app.querySelector("[data-infinite-sentinel]");
    if (!sentinel) return;
    const rect = sentinel.getBoundingClientRect();
    if (rect.top <= window.innerHeight + PREFETCH_MARGIN_PX) {
      requestBatch(meta.nextLoaded, meta);
    }
  };

  const ensureSentinelObserver = (app) => {
    const sentinel = app?.querySelector("[data-infinite-sentinel]") || null;
    if (sentinel === observedSentinel) return;

    if (sentinelObserver) {
      sentinelObserver.disconnect();
      sentinelObserver = null;
    }
    observedSentinel = sentinel;

    if (!sentinel || typeof window.IntersectionObserver !== "function") return;

    sentinelObserver = new window.IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          maybeLoadFromSentinel(getApp());
        }
      },
      { rootMargin: PREFETCH_ROOT_MARGIN },
    );
    sentinelObserver.observe(sentinel);
  };

  const resetForSearchNavigation = () => {
    cancelInFlight();
    clearTimers();
    pendingRestore = null;
    setScrollRestorationMode("auto");
    loadState = "idle";
    requestedLoaded = null;
    requestedQuery = null;
    clearStoredSnapshot();
    window.scrollTo(0, 0);
    syncFooterUi(getApp());
  };

  const reconcile = () => {
    const app = getApp();
    if (!app) {
      ensureSentinelObserver(null);
      return;
    }

    const meta = readMeta(app);
    if (!meta) return;

    initRestoreForPageLoad(app);

    if (lastObservedQuery !== null && meta.query !== lastObservedQuery) {
      cancelInFlight();
      clearTimers();
      pendingRestore = null;
      setScrollRestorationMode("auto");
      loadState = "idle";
      requestedLoaded = null;
      requestedQuery = null;
      window.scrollTo(0, 0);
    }
    lastObservedQuery = meta.query;
    syncUrlWithQuery(meta.query);

    if (loadState === "loading") {
      const targetSatisfied =
        requestedQuery === meta.query &&
        (meta.loaded >= Math.min(requestedLoaded || 0, meta.total) ||
          !meta.hasMore);
      if (targetSatisfied) {
        if (waitTimer) {
          window.clearTimeout(waitTimer);
          waitTimer = null;
        }
        abortController = null;
        loadState = "idle";
        requestedLoaded = null;
        requestedQuery = null;
      }
    }

    if (!meta.hasMore && loadState === "error") {
      loadState = "idle";
      requestedLoaded = null;
      requestedQuery = null;
    }

    syncFooterUi(app);
    ensureSentinelObserver(app);

    if (pendingRestore) {
      drivePendingRestore(app);
    } else if (loadState === "idle") {
      window.requestAnimationFrame(() => maybeLoadFromSentinel(getApp()));
    }
  };

  document.addEventListener("datastar-fetch", (evt) => {
    const type = evt?.detail?.type;
    if (type === "datastar-patch-elements") {
      sseReady = true;
      if (restoreTimer) {
        window.clearTimeout(restoreTimer);
        restoreTimer = null;
      }
      if (pendingRestore) {
        window.requestAnimationFrame(() => drivePendingRestore(getApp()));
      }
    }
  });

  document.addEventListener(
    "click",
    (evt) => {
      const retryBtn = evt.target?.closest?.("[data-infinite-retry]");
      if (retryBtn) {
        evt.preventDefault();
        const app = getApp();
        const meta = readMeta(app);
        if (meta && meta.hasMore) {
          const target =
            requestedLoaded && requestedLoaded > meta.loaded
              ? requestedLoaded
              : meta.nextLoaded;
          if (target) {
            loadState = "idle";
            requestBatch(target, meta);
          }
        }
        return;
      }

      const clearBtn = evt.target?.closest?.("#lemma-search-clear");
      if (clearBtn && getApp()) {
        resetForSearchNavigation();
        return;
      }

      const resetNav = evt.target?.closest?.(
        "a[data-nav-link='reference'], a[data-reference-reset='true']",
      );
      if (resetNav) {
        clearStoredSnapshot();
        return;
      }

      const returnLink = evt.target?.closest?.("[data-lemma-return-link]");
      if (returnLink) {
        markReturnLinkIntent();
        return;
      }

      const app = getApp();
      if (app) {
        const profileLink = evt.target?.closest?.(
          "#lemma-results a.lemma-link, #lemma-glance-full-link",
        );
        if (profileLink) {
          saveScrollSnapshot(app);
        }
      }
    },
    true,
  );

  document.addEventListener(
    "submit",
    (evt) => {
      if (evt.target?.matches?.(".lemma-search-bar") && getApp()) {
        resetForSearchNavigation();
      }
    },
    true,
  );

  window.addEventListener(
    "scroll",
    () => {
      const app = getApp();
      if (app && loadState === "idle" && !pendingRestore) {
        maybeLoadFromSentinel(app);
      }
    },
    { passive: true },
  );

  window.addEventListener("pageshow", (evt) => {
    const app = getApp();
    if (!app) return;
    if (evt.persisted) {
      const saved = readStoredSnapshot();
      const meta = readMeta(app);
      clearStoredSnapshot();
      if (saved && meta && saved.q === meta.query) {
        applyRestoredScroll(saved.scrollY);
      }
      ensureSentinelObserver(app);
      syncUrlWithQuery(meta?.query || "");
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
      attributes: true,
      attributeFilter: [
        "data-reference-scroll",
        "data-reference-query",
        "data-reference-total",
        "data-reference-loaded",
        "data-reference-has-more",
        "data-reference-next-loaded",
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
