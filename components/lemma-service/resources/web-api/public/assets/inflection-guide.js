import "./starbase-tabs-5732213a5751.js";

const TAB_SLUGS = ["nouns", "adjectives", "pronouns", "numerals", "verbs"];
const TAB_INDEX_BY_SLUG = Object.fromEntries(TAB_SLUGS.map((s, i) => [s, i]));
const ADJ_STEM_BY_CLASS = {
  "adj-hard": "hard",
  "adj-velar": "velar",
  "adj-soft": "soft",
};

if (!window.__lemmaInflectionGuideInitialized) {
  window.__lemmaInflectionGuideInitialized = true;

  let initializedStandalone = false;
  let glossaryReturnSnapshot = null;

  const prefersReducedMotion = () =>
    Boolean(window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches);

  const buildGuideHref = (tabSlug, classKey) => {
    const params = new URLSearchParams();
    if (tabSlug && TAB_INDEX_BY_SLUG[tabSlug] !== undefined) {
      params.set("tab", tabSlug);
    }
    if (classKey) {
      params.set("class", classKey);
    }
    const qs = params.toString();
    return qs ? `/inflections?${qs}` : "/inflections";
  };

  const syncStandaloneUrl = (tabSlug, classKey) => {
    if (window.location.pathname !== "/inflections") return;
    try {
      const nextUrl = buildGuideHref(tabSlug, classKey);
      const current = `${window.location.pathname}${window.location.search}`;
      if (current !== nextUrl) {
        window.history.replaceState(window.history.state, "", nextUrl);
      }
    } catch {
      // Ignore history mutation errors in restricted contexts.
    }
  };

  const clearHighlightsIn = (scopeEl) => {
    if (!scopeEl) return;
    scopeEl.removeAttribute("data-active-highlight");
    scopeEl.querySelectorAll("[data-inflection-highlighted='true']").forEach((el) => {
      el.removeAttribute("data-inflection-highlighted");
    });
    scopeEl.querySelectorAll("[data-adj-stem-highlighted='true']").forEach((el) => {
      el.removeAttribute("data-adj-stem-highlighted");
    });
    const banner = scopeEl.querySelector("[data-inflection-highlight-banner]");
    if (banner) {
      banner.hidden = true;
    }
  };

  const applyHighlightIn = (scopeEl, classKey, label, { scroll = false } = {}) => {
    if (!scopeEl) return;
    clearHighlightsIn(scopeEl);
    if (!classKey) return;

    const target = scopeEl.querySelector(`[data-inflection-section="${CSS.escape(classKey)}"]`);
    if (!target) return;

    scopeEl.setAttribute("data-active-highlight", classKey);
    target.setAttribute("data-inflection-highlighted", "true");

    const adjStem = ADJ_STEM_BY_CLASS[classKey];
    if (adjStem) {
      scopeEl.querySelectorAll(`[data-adj-stem="${adjStem}"]`).forEach((el) => {
        el.setAttribute("data-adj-stem-highlighted", "true");
      });
    }

    const banner = scopeEl.querySelector("[data-inflection-highlight-banner]");
    const bannerLabel = scopeEl.querySelector("[data-inflection-highlight-label]");
    if (banner) {
      if (bannerLabel) {
        bannerLabel.textContent = label || target.dataset.inflectionLabel || classKey;
      }
      banner.hidden = false;
    }

    if (scroll) {
      window.requestAnimationFrame(() => {
        window.requestAnimationFrame(() => {
          target.scrollIntoView({
            block: "nearest",
            behavior: prefersReducedMotion() ? "auto" : "smooth",
          });
        });
      });
    }
  };

  const setTabsSelection = (tabsEl, tabIndex) => {
    if (!tabsEl || typeof tabIndex !== "number" || tabIndex < 0 || tabIndex >= TAB_SLUGS.length) {
      return;
    }
    tabsEl.setAttribute("selected", String(tabIndex));
    if ("selected" in tabsEl) {
      try {
        tabsEl.selected = tabIndex;
      } catch {
        // Fallback to attribute update above when element not yet upgraded.
      }
    }
  };

  const updateOverlayExpandLink = (modalEl, tabSlug, classKey) => {
    const expandLink = modalEl?.querySelector("[data-inflection-expand-link]");
    if (expandLink) {
      expandLink.setAttribute("href", buildGuideHref(tabSlug, classKey));
    }
  };

  const updateBackToGlossaryButton = (modalEl) => {
    const backBtn = modalEl?.querySelector("[data-inflection-back-glossary='true']");
    if (backBtn) {
      backBtn.hidden = !glossaryReturnSnapshot;
    }
  };

  const openOverlay = ({ tabSlug, tabIndex, classKey, label, fromGlossary = null, scroll = true }) => {
    const modal = document.getElementById("inflection-guide-modal");
    if (!modal) return false;
    const tabsEl = modal.querySelector("sb-tabs[data-inflection-tabs='overlay']");
    const resolvedIndex =
      typeof tabIndex === "number" && !Number.isNaN(tabIndex)
        ? tabIndex
        : TAB_INDEX_BY_SLUG[tabSlug] ?? 0;
    const resolvedTab = TAB_SLUGS[resolvedIndex] || "nouns";

    glossaryReturnSnapshot = fromGlossary || null;
    modal.dataset.activeTab = resolvedTab;
    setTabsSelection(tabsEl, resolvedIndex);
    applyHighlightIn(modal, classKey, label, { scroll: false });
    updateOverlayExpandLink(modal, resolvedTab, classKey);
    updateBackToGlossaryButton(modal);

    if (typeof modal.show === "function") {
      modal.show();
    } else {
      modal.setAttribute("open", "");
    }

    if (classKey && scroll) {
      window.requestAnimationFrame(() => {
        window.requestAnimationFrame(() => {
          const target = modal.querySelector(
            `[data-inflection-section="${CSS.escape(classKey)}"]`,
          );
          if (target) {
            target.scrollIntoView({
              block: "nearest",
              behavior: prefersReducedMotion() ? "auto" : "smooth",
            });
          }
        });
      });
    }
    return true;
  };

  const focusStandalone = ({ tabSlug, tabIndex, classKey, label }) => {
    const root = document.getElementById("inflection-guide-standalone");
    if (!root) return false;
    const tabsEl = root.querySelector("sb-tabs[data-inflection-tabs='standalone']");
    const resolvedIndex =
      typeof tabIndex === "number" && !Number.isNaN(tabIndex)
        ? tabIndex
        : TAB_INDEX_BY_SLUG[tabSlug] ?? 0;
    const resolvedTab = TAB_SLUGS[resolvedIndex] || "nouns";

    root.dataset.inflectionActiveTab = resolvedTab;
    setTabsSelection(tabsEl, resolvedIndex);
    if (classKey) {
      applyHighlightIn(root, classKey, label, { scroll: true });
    } else {
      clearHighlightsIn(root);
    }
    const notice = root.querySelector("#inflection-guide-notice");
    if (notice) notice.hidden = true;
    syncStandaloneUrl(resolvedTab, classKey || null);
    return true;
  };

  const initStandaloneGuide = () => {
    const root = document.getElementById("inflection-guide-standalone");
    if (!root) {
      initializedStandalone = false;
      return;
    }
    if (initializedStandalone) return;
    initializedStandalone = true;

    const initialTab = root.dataset.inflectionActiveTab || "nouns";
    const initialIndex = TAB_INDEX_BY_SLUG[initialTab] ?? 0;
    const initialClass = root.dataset.inflectionHighlightClass || "";
    const initialLabel = root.dataset.inflectionHighlightLabel || "";
    const tabsEl = root.querySelector("sb-tabs[data-inflection-tabs='standalone']");

    setTabsSelection(tabsEl, initialIndex);
    if (initialClass) {
      applyHighlightIn(root, initialClass, initialLabel, { scroll: true });
    }
  };

  const handleTabChange = (tabsEl, index) => {
    const tabSlug = TAB_SLUGS[index] || "nouns";
    const mode = tabsEl.dataset.inflectionTabs;

    if (mode === "standalone") {
      const root = document.getElementById("inflection-guide-standalone");
      if (!root) return;
      root.dataset.inflectionActiveTab = tabSlug;
      clearHighlightsIn(root);
      const notice = root.querySelector("#inflection-guide-notice");
      if (notice) notice.hidden = true;
      syncStandaloneUrl(tabSlug, null);
      return;
    }

    if (mode === "overlay") {
      const modal = document.getElementById("inflection-guide-modal");
      if (!modal) return;
      modal.dataset.activeTab = tabSlug;
      clearHighlightsIn(modal);
      updateOverlayExpandLink(modal, tabSlug, null);
    }
  };

  document.addEventListener("sb-tab-change", (evt) => {
    const tabsEl = evt.target?.closest?.("sb-tabs[data-inflection-tabs]");
    if (!tabsEl) return;
    const idx = Number(evt.detail?.index);
    if (!Number.isFinite(idx)) return;
    handleTabChange(tabsEl, idx);
  });

  document.addEventListener("sb-close", (evt) => {
    const modal = evt.target;
    if (!modal || modal.id !== "inflection-guide-modal") return;
    if (evt.detail?.reason !== "handoff-to-glossary") {
      glossaryReturnSnapshot = null;
      updateBackToGlossaryButton(modal);
    }
  });

  document.addEventListener("click", (evt) => {
    const backToGlossaryBtn = evt.target?.closest?.("[data-inflection-back-glossary='true']");
    if (backToGlossaryBtn) {
      evt.preventDefault();
      const modal = document.getElementById("inflection-guide-modal");
      const snapshot = glossaryReturnSnapshot;
      glossaryReturnSnapshot = null;
      updateBackToGlossaryButton(modal);
      if (modal && typeof modal.close === "function") {
        modal.close("handoff-to-glossary");
      }
      if (snapshot && window.__lemmaGlossary?.restoreFromInflectionGuide) {
        window.__lemmaGlossary.restoreFromInflectionGuide(snapshot);
      }
      return;
    }

    const clearBtn = evt.target?.closest?.("[data-inflection-clear-highlight]");
    if (clearBtn) {
      evt.preventDefault();
      const modal = clearBtn.closest("#inflection-guide-modal");
      if (modal) {
        clearHighlightsIn(modal);
        updateOverlayExpandLink(modal, modal.dataset.activeTab || "nouns", null);
        return;
      }
      const root = clearBtn.closest("#inflection-guide-standalone");
      if (root) {
        clearHighlightsIn(root);
        syncStandaloneUrl(root.dataset.inflectionActiveTab || "nouns", null);
      }
      return;
    }

    const switchLink = evt.target?.closest?.("[data-inflection-switch-tab]");
    if (switchLink) {
      if (evt.metaKey || evt.ctrlKey || evt.shiftKey || evt.altKey || evt.button !== 0) {
        return;
      }
      const targetTab = switchLink.dataset.inflectionSwitchTab;
      const targetIdx = TAB_INDEX_BY_SLUG[targetTab];
      if (targetIdx === undefined) return;
      const scope =
        switchLink.closest("#inflection-guide-modal") ||
        switchLink.closest("#inflection-guide-standalone");
      const tabsEl = scope?.querySelector("sb-tabs[data-inflection-tabs]");
      if (tabsEl) {
        evt.preventDefault();
        setTabsSelection(tabsEl, targetIdx);
        handleTabChange(tabsEl, targetIdx);
        return;
      }
    }

    const classLink = evt.target?.closest?.("a[data-inflection-class-link='true']");
    if (!classLink) return;
    if (evt.metaKey || evt.ctrlKey || evt.shiftKey || evt.altKey || evt.button !== 0) {
      return;
    }
    const modal = document.getElementById("inflection-guide-modal");
    if (!modal) return;

    evt.preventDefault();
    const classKey = classLink.dataset.inflectionClass || "";
    const tabSlug = classLink.dataset.inflectionTab || "nouns";
    const tabIndex = Number(classLink.dataset.inflectionTabIndex);
    const label = classLink.dataset.inflectionLabel || classLink.textContent?.trim() || "";
    openOverlay({ tabSlug, tabIndex, classKey, label });
  });

  window.__lemmaInflectionGuide = {
    openOverlay,
    focusStandalone,
    buildGuideHref,
  };

  const startObserver = () => {
    if (!document.body) return;
    const observer = new MutationObserver(() => {
      initStandaloneGuide();
    });
    observer.observe(document.body, { childList: true, subtree: true });
    initStandaloneGuide();
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startObserver, { once: true });
  } else {
    startObserver();
  }
}
