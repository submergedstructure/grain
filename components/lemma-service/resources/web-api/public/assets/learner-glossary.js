if (!window.__lemmaGlossaryInitialized) {
  window.__lemmaGlossaryInitialized = true;

  let cachedCatalog = null;
  let historyStack = [];
  let returnModal = null;
  let returnFocusEl = null;
  let initializedStandalone = false;

  const prefersReducedMotion = () =>
    Boolean(window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches);

  const foldPolish = (text) => {
    if (!text) return "";
    return String(text)
      .trim()
      .toLowerCase()
      .replace(/ł/g, "l")
      .replace(/ß/g, "ss")
      .normalize("NFD")
      .replace(/[\u0300-\u036f]/g, "")
      .replace(/\s+/g, " ")
      .trim();
  };

  const loadCatalog = () => {
    if (cachedCatalog) return cachedCatalog;
    const dataEl = document.getElementById("learner-glossary-data");
    const raw = dataEl?.dataset?.glossaryJson;
    if (!raw) return null;
    try {
      const parsed = JSON.parse(raw);
      const entries = (parsed.entries || []).map((entry, idx) => {
        const foldedSlug = foldPolish(entry.slug);
        const foldedTitle = foldPolish(entry.title);
        const foldedPolishName = foldPolish(entry.polishName);
        const foldedAliases = (entry.aliases || []).map(foldPolish);
        const headFields = [foldedSlug, foldedTitle, foldedPolishName, ...foldedAliases].filter(Boolean);
        const bodyText = [
          ...headFields,
          foldPolish(entry.lead),
          ...(entry.examples || []).map(foldPolish),
        ]
          .filter(Boolean)
          .join(" ");
        return {
          ...entry,
          _order: idx,
          _headFields: headFields,
          _bodyText: bodyText,
        };
      });
      const bySlug = Object.fromEntries(entries.map((e) => [e.slug, e]));
      cachedCatalog = {
        categories: parsed.categories || [],
        entries,
        bySlug,
      };
      return cachedCatalog;
    } catch {
      return null;
    }
  };

  const searchEntries = (entries, categorySlug, queryText) => {
    const catFiltered =
      categorySlug && categorySlug !== "all"
        ? entries.filter((e) => e.categorySlug === categorySlug)
        : entries;
    const foldedQ = foldPolish(queryText);
    if (!foldedQ) return catFiltered;
    const tokens = foldedQ.split(" ").filter(Boolean);
    const ranked = [];
    for (const entry of catFiltered) {
      let tier = null;
      if (entry._headFields.some((f) => f === foldedQ)) {
        tier = 0;
      } else if (entry._headFields.some((f) => f.startsWith(foldedQ))) {
        tier = 1;
      } else if (entry._headFields.some((f) => f.includes(foldedQ))) {
        tier = 2;
      } else if (
        entry._bodyText.includes(foldedQ) ||
        (tokens.length > 1 && tokens.every((t) => entry._bodyText.includes(t)))
      ) {
        tier = 3;
      }
      if (tier !== null) {
        ranked.push([tier, entry._order, entry]);
      }
    }
    ranked.sort((a, b) => a[0] - b[0] || a[1] - b[1]);
    return ranked.map((r) => r[2]);
  };

  const buildGlossaryHref = ({ entry, category, q } = {}) => {
    const params = new URLSearchParams();
    if (entry) params.set("entry", entry);
    if (category && category !== "all") params.set("category", category);
    const trimmedQ = (q || "").trim();
    if (trimmedQ) params.set("q", trimmedQ);
    const qs = params.toString();
    return qs ? `/glossary?${qs}` : "/glossary";
  };

  const syncStandaloneUrl = (state) => {
    if (window.location.pathname !== "/glossary") return;
    try {
      const nextUrl = buildGlossaryHref(state);
      const current = `${window.location.pathname}${window.location.search}`;
      if (current !== nextUrl) {
        window.history.replaceState(window.history.state, "", nextUrl);
      }
    } catch {
      // Ignore history mutation errors in restricted contexts.
    }
  };

  const renderOverlayEntry = (modal, entry) => {
    if (!modal || !entry) return;
    modal.dataset.activeGlossarySlug = entry.slug;

    const titleEl = modal.querySelector("#glossary-overlay-title");
    const categoryEl = modal.querySelector("#glossary-overlay-category");
    const polishEl = modal.querySelector("#glossary-overlay-polish-name");
    const leadEl = modal.querySelector("#glossary-overlay-lead");
    const examplesWrap = modal.querySelector("#glossary-overlay-examples-wrap");
    const examplesList = modal.querySelector("#glossary-overlay-examples");
    const aliasesEl = modal.querySelector("#glossary-overlay-aliases");
    const relatedWrap = modal.querySelector("#glossary-overlay-related-wrap");
    const relatedRow = modal.querySelector("#glossary-overlay-related");
    const inflectionsWrap = modal.querySelector("#glossary-overlay-inflections-wrap");
    const inflectionsRow = modal.querySelector("#glossary-overlay-inflections");
    const expandLink = modal.querySelector("#glossary-overlay-expand-link");
    const backBtn = modal.querySelector("#glossary-overlay-back-btn");

    if (titleEl) titleEl.textContent = entry.title;
    if (categoryEl) categoryEl.textContent = entry.categoryLabel || "";

    if (polishEl) {
      if (entry.polishName) {
        polishEl.textContent = `Polish: ${entry.polishName}`;
        polishEl.hidden = false;
      } else {
        polishEl.textContent = "";
        polishEl.hidden = true;
      }
    }

    if (leadEl) leadEl.textContent = entry.lead || "";

    if (examplesWrap && examplesList) {
      examplesList.replaceChildren();
      const examples = entry.examples || [];
      if (examples.length > 0) {
        for (const ex of examples) {
          const li = document.createElement("li");
          li.textContent = ex;
          examplesList.appendChild(li);
        }
        examplesWrap.hidden = false;
      } else {
        examplesWrap.hidden = true;
      }
    }

    if (aliasesEl) {
      const aliases = entry.aliases || [];
      if (aliases.length > 0) {
        aliasesEl.textContent = `Also searched as: ${aliases.join(", ")}`;
        aliasesEl.hidden = false;
      } else {
        aliasesEl.textContent = "";
        aliasesEl.hidden = true;
      }
    }

    if (relatedWrap && relatedRow) {
      relatedRow.replaceChildren();
      const related = entry.related || [];
      if (related.length > 0) {
        for (const rel of related) {
          const btn = document.createElement("button");
          btn.type = "button";
          btn.className = "glossary-related-btn";
          btn.dataset.glossaryOverlayJump = rel.slug;
          btn.textContent = rel.title || rel.slug;
          relatedRow.appendChild(btn);
        }
        relatedWrap.hidden = false;
      } else {
        relatedWrap.hidden = true;
      }
    }

    if (inflectionsWrap && inflectionsRow) {
      inflectionsRow.replaceChildren();
      const links = entry.inflectionLinks || [];
      if (links.length > 0) {
        for (const link of links) {
          const a = document.createElement("a");
          a.className = "inflection-class-badge";
          a.href = link.href || "/inflections";
          a.dataset.glossaryInflectionLink = "true";
          a.dataset.inflectionTab = link.tabSlug || "nouns";
          a.dataset.inflectionTabIndex = String(link.tabIndex ?? 0);
          if (link.classKey) a.dataset.inflectionClass = link.classKey;
          a.dataset.inflectionLabel = link.label || "";
          a.textContent = link.label || "Open Inflection Guide";
          inflectionsRow.appendChild(a);
        }
        inflectionsWrap.hidden = false;
      } else {
        inflectionsWrap.hidden = true;
      }
    }

    if (expandLink) {
      expandLink.setAttribute("href", buildGlossaryHref({ entry: entry.slug }));
    }

    if (backBtn) {
      if (historyStack.length > 1) {
        backBtn.textContent = "← Back";
        backBtn.hidden = false;
      } else if (returnModal) {
        backBtn.textContent =
          returnModal.id === "inflection-guide-modal"
            ? "← Back to Inflection Guide"
            : "← Back";
        backBtn.hidden = false;
      } else {
        backBtn.hidden = true;
      }
    }
  };

  const clearOverlaySearch = (modal) => {
    const input = modal?.querySelector("#glossary-overlay-search");
    const resultsEl = modal?.querySelector("#glossary-overlay-search-results");
    if (input) input.value = "";
    if (resultsEl) {
      resultsEl.replaceChildren();
      resultsEl.hidden = true;
    }
  };

  const renderOverlaySearchResults = (modal, queryText) => {
    const catalog = loadCatalog();
    const resultsEl = modal?.querySelector("#glossary-overlay-search-results");
    if (!catalog || !resultsEl) return;
    const trimmed = (queryText || "").trim();
    resultsEl.replaceChildren();
    if (!trimmed) {
      resultsEl.hidden = true;
      return;
    }
    const matches = searchEntries(catalog.entries, "all", trimmed).slice(0, 12);
    if (matches.length === 0) {
      const li = document.createElement("li");
      li.className = "glossary-overlay-result-meta";
      li.style.padding = "0.45rem 0.6rem";
      li.textContent = `No glossary entries matched "${trimmed}".`;
      resultsEl.appendChild(li);
      resultsEl.hidden = false;
      return;
    }
    for (const entry of matches) {
      const li = document.createElement("li");
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "glossary-overlay-result-btn";
      btn.dataset.glossaryOverlayJump = entry.slug;

      const head = document.createElement("span");
      head.className = "glossary-overlay-result-head";
      const titleSpan = document.createElement("span");
      titleSpan.className = "glossary-overlay-result-title";
      titleSpan.textContent = entry.title;
      const catSpan = document.createElement("span");
      catSpan.className = "glossary-overlay-result-cat";
      catSpan.textContent = entry.categoryLabel;
      head.append(titleSpan, catSpan);

      btn.appendChild(head);
      if (entry.polishName) {
        const meta = document.createElement("span");
        meta.className = "glossary-overlay-result-meta";
        meta.textContent = entry.polishName;
        btn.appendChild(meta);
      }
      li.appendChild(btn);
      resultsEl.appendChild(li);
    }
    resultsEl.hidden = false;
  };

  const focusOverlayTitle = (modal, { defer = false } = {}) => {
    const titleEl = modal?.querySelector("#glossary-overlay-title");
    if (!titleEl) return;
    const applyFocus = () => {
      if (document.activeElement?.id === "glossary-overlay-search") return;
      try {
        titleEl.focus({ preventScroll: true });
      } catch {
        // Ignore focus errors if element is not focusable.
      }
    };
    if (defer) {
      window.requestAnimationFrame(applyFocus);
    } else {
      applyFocus();
    }
  };

  const navigateInOverlay = (slug) => {
    const catalog = loadCatalog();
    const modal = document.getElementById("learner-glossary-modal");
    const entry = catalog?.bySlug?.[slug];
    if (!modal || !entry) return false;
    if (historyStack[historyStack.length - 1] !== slug) {
      historyStack.push(slug);
    }
    clearOverlaySearch(modal);
    renderOverlayEntry(modal, entry);
    focusOverlayTitle(modal, { defer: false });
    return true;
  };

  const openOverlay = (slug, { openerEl = null, historyStackOverride = null, returnModalOverride = undefined } = {}) => {
    const catalog = loadCatalog();
    const modal = document.getElementById("learner-glossary-modal");
    const entry = catalog?.bySlug?.[slug];
    if (!modal || !entry) return false;

    const alreadyOpen = Boolean(modal.isOpen || modal.hasAttribute("open"));

    if (alreadyOpen && !historyStackOverride) {
      return navigateInOverlay(slug);
    }

    if (returnModalOverride !== undefined) {
      returnModal = returnModalOverride;
      returnFocusEl = openerEl || returnFocusEl;
    } else {
      const parentModal = openerEl?.closest?.("sb-modal");
      if (parentModal && parentModal.id && parentModal.id !== "learner-glossary-modal") {
        const snapshot = {
          id: parentModal.id,
          openerEl,
        };
        if (parentModal.id === "inflection-guide-modal") {
          snapshot.inflectionState = {
            tabSlug: parentModal.dataset.activeTab || "nouns",
            classKey: parentModal.getAttribute("data-active-highlight") || "",
            label: parentModal.querySelector("[data-inflection-highlight-label]")?.textContent || "",
          };
        }
        returnModal = snapshot;
        returnFocusEl = null;
        if (typeof parentModal.close === "function") {
          parentModal.close("handoff-to-glossary");
        } else {
          parentModal.removeAttribute("open");
        }
      } else {
        returnModal = null;
        returnFocusEl = openerEl || document.activeElement;
      }
    }

    historyStack = Array.isArray(historyStackOverride) && historyStackOverride.length > 0
      ? [...historyStackOverride]
      : [slug];

    clearOverlaySearch(modal);
    renderOverlayEntry(modal, entry);

    if (typeof modal.show === "function") {
      modal.show();
    } else {
      modal.setAttribute("open", "");
    }

    focusOverlayTitle(modal, { defer: true });
    return true;
  };

  const restoreFromInflectionGuide = (snapshot) => {
    if (!snapshot?.slug) return false;
    return openOverlay(snapshot.slug, {
      openerEl: snapshot.returnFocusEl || null,
      historyStackOverride: snapshot.historyStack || [snapshot.slug],
      returnModalOverride: null,
    });
  };

  const handleOverlayClose = (evt) => {
    const modal = evt.target;
    if (!modal || modal.id !== "learner-glossary-modal") return;
    const reason = evt.detail?.reason || "";
    if (reason === "handoff-to-inflections" || reason === "handoff-to-standalone-inflections") {
      return;
    }

    const modalToRestore = returnModal;
    const focusTarget = returnFocusEl;
    returnModal = null;
    returnFocusEl = null;
    historyStack = [];
    clearOverlaySearch(modal);

    if (modalToRestore) {
      const parent = document.getElementById(modalToRestore.id);
      if (parent) {
        if (
          parent.id === "inflection-guide-modal" &&
          modalToRestore.inflectionState &&
          window.__lemmaInflectionGuide?.openOverlay
        ) {
          window.__lemmaInflectionGuide.openOverlay({
            tabSlug: modalToRestore.inflectionState.tabSlug,
            classKey: modalToRestore.inflectionState.classKey,
            label: modalToRestore.inflectionState.label,
            scroll: false,
          });
        } else if (typeof parent.show === "function") {
          parent.show();
        } else {
          parent.setAttribute("open", "");
        }
        if (modalToRestore.openerEl?.isConnected) {
          window.requestAnimationFrame(() => {
            try {
              modalToRestore.openerEl.focus({ preventScroll: true });
            } catch {
              // Ignore focus restoration failures.
            }
          });
        }
        return;
      }
    }

    if (focusTarget?.isConnected) {
      window.requestAnimationFrame(() => {
        try {
          focusTarget.focus({ preventScroll: true });
        } catch {
          // Ignore focus restoration failures.
        }
      });
    }
  };

  const applyStandaloneState = (root, { category, q, focusedSlug, scrollToFocus = false }) => {
    const catalog = loadCatalog();
    if (!root || !catalog) return;

    const resolvedCat = category || "all";
    const resolvedQ = q || "";
    const matches = searchEntries(catalog.entries, resolvedCat, resolvedQ);
    const visibleSlugs = new Set(matches.map((e) => e.slug));

    root.dataset.glossaryActiveCategory = resolvedCat;
    root.dataset.glossaryQuery = resolvedQ;
    if (focusedSlug) {
      root.dataset.glossaryFocusedSlug = focusedSlug;
    } else {
      delete root.dataset.glossaryFocusedSlug;
    }

    root.querySelectorAll("[data-glossary-category-btn]").forEach((btn) => {
      btn.setAttribute("aria-pressed", btn.dataset.glossaryCategoryBtn === resolvedCat ? "true" : "false");
    });

    const clearSearchBtn = root.querySelector("#glossary-search-clear");
    if (clearSearchBtn) {
      clearSearchBtn.hidden = !resolvedQ.trim();
    }

    const searchInput = root.querySelector("#glossary-search");
    if (searchInput && searchInput.value !== resolvedQ) {
      searchInput.value = resolvedQ;
    }

    root.querySelectorAll("[data-glossary-entry-card]").forEach((card) => {
      const slug = card.dataset.glossaryEntryCard;
      card.hidden = !visibleSlugs.has(slug);
      if (focusedSlug && slug === focusedSlug) {
        card.setAttribute("data-glossary-focused", "true");
      } else {
        card.removeAttribute("data-glossary-focused");
      }
    });

    root.querySelectorAll("[data-glossary-category-section]").forEach((sec) => {
      const anyVisible = Array.from(sec.querySelectorAll("[data-glossary-entry-card]")).some(
        (card) => !card.hidden,
      );
      sec.hidden = !anyVisible;
    });

    const emptyEl = root.querySelector("#glossary-empty");
    if (emptyEl) {
      emptyEl.hidden = matches.length > 0;
    }

    const summaryEl = root.querySelector("#glossary-result-summary");
    if (summaryEl) {
      const total = catalog.entries.length;
      const count = matches.length;
      const noun = count === 1 ? "entry" : "entries";
      if (resolvedQ.trim()) {
        summaryEl.textContent = `Showing ${count} of ${total} glossary ${noun} for "${resolvedQ.trim()}"`;
      } else if (resolvedCat === "all") {
        summaryEl.textContent = `Showing all ${total} curated glossary entries across 4 categories`;
      } else {
        summaryEl.textContent = `Showing ${count} glossary ${noun} in this category`;
      }
    }

    const focusedBanner = root.querySelector("[data-glossary-focused-banner]");
    const focusedLabel = root.querySelector("[data-glossary-focused-label]");
    const focusedEntry = focusedSlug ? catalog.bySlug[focusedSlug] : null;
    if (focusedBanner) {
      if (focusedEntry) {
        if (focusedLabel) focusedLabel.textContent = focusedEntry.title;
        focusedBanner.hidden = false;
      } else {
        focusedBanner.hidden = true;
      }
    }

    syncStandaloneUrl({
      entry: focusedEntry ? focusedEntry.slug : null,
      category: resolvedCat,
      q: resolvedQ,
    });

    if (scrollToFocus && focusedEntry) {
      const targetCard = root.querySelector(
        `[data-glossary-entry-card="${CSS.escape(focusedEntry.slug)}"]`,
      );
      if (targetCard && !targetCard.hidden) {
        window.requestAnimationFrame(() => {
          window.requestAnimationFrame(() => {
            targetCard.scrollIntoView({
              block: "center",
              behavior: prefersReducedMotion() ? "auto" : "smooth",
            });
          });
        });
      }
    }
  };

  const initStandaloneGlossary = () => {
    const root = document.getElementById("learner-glossary-standalone");
    if (!root) {
      initializedStandalone = false;
      return;
    }
    if (initializedStandalone) return;
    initializedStandalone = true;

    const initialFocus = root.dataset.glossaryFocusedSlug || "";
    if (initialFocus) {
      const targetCard = root.querySelector(
        `[data-glossary-entry-card="${CSS.escape(initialFocus)}"]`,
      );
      if (targetCard && !targetCard.hidden) {
        window.requestAnimationFrame(() => {
          window.requestAnimationFrame(() => {
            targetCard.scrollIntoView({
              block: "center",
              behavior: prefersReducedMotion() ? "auto" : "smooth",
            });
          });
        });
      }
    }
  };

  document.addEventListener("sb-close", handleOverlayClose);

  document.addEventListener("input", (evt) => {
    const overlaySearch = evt.target?.closest?.("#glossary-overlay-search");
    if (overlaySearch) {
      const modal = overlaySearch.closest("#learner-glossary-modal");
      renderOverlaySearchResults(modal, overlaySearch.value);
      return;
    }

    const standaloneSearch = evt.target?.closest?.("#glossary-search");
    if (standaloneSearch) {
      const root = document.getElementById("learner-glossary-standalone");
      if (!root) return;
      const notice = root.querySelector("#glossary-notice");
      if (notice) notice.hidden = true;
      applyStandaloneState(root, {
        category: root.dataset.glossaryActiveCategory || "all",
        q: standaloneSearch.value,
        focusedSlug: "",
        scrollToFocus: false,
      });
    }
  });

  document.addEventListener("keydown", (evt) => {
    if (evt.key === "Escape") {
      const overlaySearch = evt.target?.closest?.("#glossary-overlay-search");
      if (overlaySearch && overlaySearch.value.trim()) {
        evt.preventDefault();
        evt.stopPropagation();
        clearOverlaySearch(overlaySearch.closest("#learner-glossary-modal"));
      }
    }
  });

  document.addEventListener("submit", (evt) => {
    const form = evt.target?.closest?.("form[data-glossary-search-form='true']");
    if (!form) return;
    const root = document.getElementById("learner-glossary-standalone");
    if (!root) return;
    evt.preventDefault();
    const input = form.querySelector("#glossary-search");
    applyStandaloneState(root, {
      category: root.dataset.glossaryActiveCategory || "all",
      q: input?.value || "",
      focusedSlug: "",
      scrollToFocus: false,
    });
  });

  document.addEventListener("click", (evt) => {
    const backBtn = evt.target?.closest?.("[data-glossary-overlay-back='true']");
    if (backBtn) {
      evt.preventDefault();
      const modal = document.getElementById("learner-glossary-modal");
      if (!modal) return;
      if (historyStack.length > 1) {
        historyStack.pop();
        const prevSlug = historyStack[historyStack.length - 1];
        const catalog = loadCatalog();
        const prevEntry = catalog?.bySlug?.[prevSlug];
        if (prevEntry) {
          clearOverlaySearch(modal);
          renderOverlayEntry(modal, prevEntry);
          focusOverlayTitle(modal);
        }
      } else if (returnModal) {
        if (typeof modal.close === "function") {
          modal.close("back-to-parent");
        } else {
          modal.removeAttribute("open");
        }
      }
      return;
    }

    const overlayJump = evt.target?.closest?.("[data-glossary-overlay-jump]");
    if (overlayJump) {
      evt.preventDefault();
      const slug = overlayJump.dataset.glossaryOverlayJump;
      if (slug) navigateInOverlay(slug);
      return;
    }

    const inflectionLink = evt.target?.closest?.("a[data-glossary-inflection-link='true']");
    if (inflectionLink) {
      if (evt.metaKey || evt.ctrlKey || evt.shiftKey || evt.altKey || evt.button !== 0) {
        return;
      }
      const tabSlug = inflectionLink.dataset.inflectionTab || "nouns";
      const tabIndex = Number(inflectionLink.dataset.inflectionTabIndex);
      const classKey = inflectionLink.dataset.inflectionClass || "";
      const label = inflectionLink.dataset.inflectionLabel || inflectionLink.textContent?.trim() || "";
      const modal = document.getElementById("learner-glossary-modal");
      const currentSlug = modal?.dataset?.activeGlossarySlug || historyStack[historyStack.length - 1] || "";

      if (document.getElementById("inflection-guide-standalone") && window.__lemmaInflectionGuide?.focusStandalone) {
        evt.preventDefault();
        returnModal = null;
        returnFocusEl = null;
        historyStack = [];
        if (modal && typeof modal.close === "function") {
          modal.close("handoff-to-standalone-inflections");
        }
        window.__lemmaInflectionGuide.focusStandalone({ tabSlug, tabIndex, classKey, label });
        return;
      }

      if (document.getElementById("inflection-guide-modal") && window.__lemmaInflectionGuide?.openOverlay) {
        evt.preventDefault();
        const glossarySnapshot = {
          slug: currentSlug,
          historyStack: [...historyStack],
          returnFocusEl,
        };
        returnModal = null;
        returnFocusEl = null;
        historyStack = [];
        if (modal && typeof modal.close === "function") {
          modal.close("handoff-to-inflections");
        }
        window.__lemmaInflectionGuide.openOverlay({
          tabSlug,
          tabIndex,
          classKey,
          label,
          fromGlossary: glossarySnapshot,
        });
        return;
      }
    }

    const catBtn = evt.target?.closest?.("[data-glossary-category-btn]");
    if (catBtn) {
      const root = document.getElementById("learner-glossary-standalone");
      if (!root) return;
      evt.preventDefault();
      const notice = root.querySelector("#glossary-notice");
      if (notice) notice.hidden = true;
      applyStandaloneState(root, {
        category: catBtn.dataset.glossaryCategoryBtn || "all",
        q: root.dataset.glossaryQuery || "",
        focusedSlug: "",
        scrollToFocus: false,
      });
      return;
    }

    const clearFocusBtn = evt.target?.closest?.("[data-glossary-clear-focus='true']");
    if (clearFocusBtn) {
      const root = document.getElementById("learner-glossary-standalone");
      if (!root) return;
      evt.preventDefault();
      applyStandaloneState(root, {
        category: root.dataset.glossaryActiveCategory || "all",
        q: root.dataset.glossaryQuery || "",
        focusedSlug: "",
        scrollToFocus: false,
      });
      return;
    }

    const clearSearchBtn = evt.target?.closest?.("[data-glossary-clear-search='true']");
    if (clearSearchBtn) {
      const root = document.getElementById("learner-glossary-standalone");
      if (!root) return;
      evt.preventDefault();
      applyStandaloneState(root, {
        category: root.dataset.glossaryActiveCategory || "all",
        q: "",
        focusedSlug: "",
        scrollToFocus: false,
      });
      root.querySelector("#glossary-search")?.focus?.();
      return;
    }

    const resetBtn = evt.target?.closest?.("[data-glossary-reset-filters='true']");
    if (resetBtn) {
      const root = document.getElementById("learner-glossary-standalone");
      if (!root) return;
      evt.preventDefault();
      applyStandaloneState(root, {
        category: "all",
        q: "",
        focusedSlug: "",
        scrollToFocus: false,
      });
      return;
    }

    const focusLink = evt.target?.closest?.("a[data-glossary-focus-link]");
    if (focusLink) {
      if (evt.metaKey || evt.ctrlKey || evt.shiftKey || evt.altKey || evt.button !== 0) {
        return;
      }
      const root = document.getElementById("learner-glossary-standalone");
      if (root) {
        evt.preventDefault();
        const slug = focusLink.dataset.glossaryFocusLink;
        const notice = root.querySelector("#glossary-notice");
        if (notice) notice.hidden = true;
        applyStandaloneState(root, {
          category: "all",
          q: "",
          focusedSlug: slug,
          scrollToFocus: true,
        });
        return;
      }
    }

    const trigger = evt.target?.closest?.("[data-glossary-term]");
    if (!trigger) return;
    if (evt.metaKey || evt.ctrlKey || evt.shiftKey || evt.altKey || evt.button !== 0) {
      return;
    }
    const slug = trigger.dataset.glossaryTerm;
    if (!slug) return;
    evt.preventDefault();
    evt.stopPropagation();
    openOverlay(slug, { openerEl: trigger });
  });

  window.__lemmaGlossary = {
    openOverlay,
    restoreFromInflectionGuide,
    buildGlossaryHref,
    searchEntries: (q, cat = "all") => {
      const catalog = loadCatalog();
      return catalog ? searchEntries(catalog.entries, cat, q) : [];
    },
  };

  const startObserver = () => {
    if (!document.body) return;
    const observer = new MutationObserver(() => {
      initStandaloneGlossary();
    });
    observer.observe(document.body, { childList: true, subtree: true });
    initStandaloneGlossary();
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startObserver, { once: true });
  } else {
    startObserver();
  }
}
