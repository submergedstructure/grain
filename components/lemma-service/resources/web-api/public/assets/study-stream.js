const TRANSITION_VARIANTS = [
  "rise-pop",
  "tilt-left",
  "scale-snap",
  "tilt-right",
  "glide-up",
];

const NOTE_VISIBILITY_NOTICE =
  "Personal notes are private to your account and appear only on the back of Study Cards (never on the front) and on the Lemma Profile.";

const PENDING_TTL_MS = 10000;
const NOTE_SYNC_TTL_MS = 6000;
const NOTE_MAX_LENGTH = 1000;

if (!window.__lemmaStudyStreamInitialized) {
  window.__lemmaStudyStreamInitialized = true;

  let transitionIndex = 0;
  let pendingCompleted = null;
  let pendingUnlockAdvance = null;
  let observedActiveEl = null;
  let activeIntersectionObserver = null;
  let observedStickyEl = null;
  let stickyResizeObserver = null;
  let transitionCleanupTimer = null;
  let syncingExtraDetails = false;
  let lastAppliedServerExtraDetails = null;
  let localExtraDetailsPref = null;
  let pendingExtraDetailsSync = null;
  let hasLandedOnActive = false;
  let settingsSubmitPending = null;

  const notesBySlug = new Map();
  const pendingNoteSync = new Map();

  const getApp = () => document.querySelector("main#app[data-study-mode]");

  const isAuthenticatedStudy = (app) =>
    app?.dataset?.studyMode === "authenticated";

  const prefersReducedMotion = () =>
    Boolean(window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches);

  const anyModalOpen = () => {
    const modals = document.querySelectorAll("sb-modal");
    for (const modal of modals) {
      if (modal.isOpen || modal.hasAttribute("open")) return true;
      const dialog = modal.shadowRoot?.querySelector("dialog");
      if (dialog && (dialog.open || dialog.matches(":modal"))) return true;
    }
    return false;
  };

  const isModalOpen = (modal) => {
    if (!modal) return false;
    if (modal.isOpen || modal.hasAttribute("open")) return true;
    const dialog = modal.shadowRoot?.querySelector("dialog");
    return Boolean(dialog && (dialog.open || dialog.matches(":modal")));
  };

  const isEditable = (target) => {
    if (!target || !(target instanceof Element)) return false;
    return Boolean(
      target.closest(
        "input, textarea, select, [contenteditable='true'], [contenteditable='']",
      ),
    );
  };

  const announce = (message) => {
    const el = document.getElementById("study-stream-announcer");
    if (!el || !message) return;
    if (el.textContent === message) {
      el.textContent = "";
      window.requestAnimationFrame(() => {
        el.textContent = message;
      });
    } else {
      el.textContent = message;
    }
  };

  const syncStickyHeight = (app) => {
    if (!app) return;
    const stickyEl = app.querySelector("#study-sticky-chrome");
    if (!stickyEl) return;
    const height = Math.ceil(stickyEl.getBoundingClientRect().height);
    if (height > 0) {
      app.style.setProperty("--study-sticky-height", `${height}px`);
    }
  };

  const ensureStickyObserver = (app) => {
    const stickyEl = app?.querySelector("#study-sticky-chrome") || null;
    if (stickyEl === observedStickyEl) return;
    if (stickyResizeObserver) {
      stickyResizeObserver.disconnect();
      stickyResizeObserver = null;
    }
    observedStickyEl = stickyEl;
    if (stickyEl && typeof window.ResizeObserver === "function") {
      stickyResizeObserver = new window.ResizeObserver(() => {
        syncStickyHeight(getApp());
        updateJumpPopover(getApp());
      });
      stickyResizeObserver.observe(stickyEl);
    }
  };

  const nextTransitionVariant = () => {
    if (prefersReducedMotion()) return "reduced-fade";
    const variant =
      TRANSITION_VARIANTS[transitionIndex % TRANSITION_VARIANTS.length];
    transitionIndex += 1;
    return variant;
  };

  const stripTransitionClasses = (el) => {
    if (!el) return;
    el.classList.remove("study-stream-enter", "study-enter-reduced-fade");
    for (const v of TRANSITION_VARIANTS) {
      el.classList.remove(`study-enter-${v}`);
    }
  };

  const applyEntranceTransition = (el) => {
    if (!el) return;
    if (transitionCleanupTimer) {
      window.clearTimeout(transitionCleanupTimer);
      transitionCleanupTimer = null;
    }
    stripTransitionClasses(el);
    void el.offsetWidth;
    const variant = nextTransitionVariant();
    el.dataset.streamTransition = variant;
    el.classList.add("study-stream-enter", `study-enter-${variant}`);

    const cleanup = () => {
      if (transitionCleanupTimer) {
        window.clearTimeout(transitionCleanupTimer);
        transitionCleanupTimer = null;
      }
      stripTransitionClasses(el);
    };

    el.addEventListener("animationend", cleanup, { once: true });
    transitionCleanupTimer = window.setTimeout(cleanup, 520);
  };

  const getActiveTarget = (app) =>
    app?.querySelector(
      "#study-stream-active #study-card, #study-stream-active #study-empty",
    ) || null;

  const updateJumpPopover = (app) => {
    const popover = document.getElementById("study-jump-popover");
    const labelEl = document.getElementById("study-jump-label");
    if (!popover || !labelEl) return;

    const activeEl = getActiveTarget(app);
    if (!activeEl) {
      popover.hidden = true;
      popover.dataset.visible = "false";
      return;
    }

    let kind = "empty";
    let label = "Jump to bottom";
    if (activeEl.id === "study-card") {
      kind = "card";
      label = "Jump to current card";
    } else if (activeEl.dataset.caughtUp === "true") {
      kind = "caught-up";
      label = "Jump to caught-up summary";
    }

    if (labelEl.textContent !== label) {
      labelEl.textContent = label;
    }
    popover.dataset.targetKind = kind;

    const stickyEl = app?.querySelector("#study-sticky-chrome");
    const stickyHeight = stickyEl ? stickyEl.getBoundingClientRect().height : 0;
    const visibleTop = Math.max(0, stickyHeight);
    const visibleBottom =
      window.innerHeight || document.documentElement.clientHeight || 0;
    const rect = activeEl.getBoundingClientRect();
    const overlapPx = Math.max(
      0,
      Math.min(rect.bottom, visibleBottom) - Math.max(rect.top, visibleTop),
    );
    const minNeededPx = Math.min(80, Math.max(24, rect.height * 0.25));
    const isInView = rect.height > 0 && overlapPx >= minNeededPx;

    popover.hidden = isInView;
    popover.dataset.visible = isInView ? "false" : "true";
  };

  const ensureActiveObserver = (app) => {
    const activeEl = getActiveTarget(app);
    if (activeEl === observedActiveEl) return;
    if (activeIntersectionObserver) {
      activeIntersectionObserver.disconnect();
      activeIntersectionObserver = null;
    }
    observedActiveEl = activeEl;
    if (activeEl && typeof window.IntersectionObserver === "function") {
      activeIntersectionObserver = new window.IntersectionObserver(
        () => {
          updateJumpPopover(getApp());
        },
        { threshold: [0, 0.1, 0.25, 0.5] },
      );
      activeIntersectionObserver.observe(activeEl);
    }
  };

  const computeScrollTargetY = (app, activeEl) => {
    syncStickyHeight(app);
    const stickyEl = app?.querySelector("#study-sticky-chrome");
    const stickyHeight = stickyEl ? stickyEl.getBoundingClientRect().height : 0;
    const rect = activeEl.getBoundingClientRect();
    return Math.max(
      0,
      Math.round(window.scrollY + rect.top - stickyHeight - 16),
    );
  };

  const scrollToActiveTarget = (
    activeEl,
    { focus = false, announceMessage = null, instant = false } = {},
  ) => {
    if (!activeEl) return;
    window.requestAnimationFrame(() => {
      const app = getApp();
      const targetY = computeScrollTargetY(app, activeEl);
      window.scrollTo({
        top: targetY,
        behavior: instant || prefersReducedMotion() ? "auto" : "smooth",
      });
      if (focus && !anyModalOpen() && !isEditable(document.activeElement)) {
        activeEl.focus({ preventScroll: true });
      }
      if (announceMessage) {
        announce(announceMessage);
      }
      updateJumpPopover(app);
    });
  };

  const setDetailsOpen = (detailsEl, nextOpen, { snap = false } = {}) => {
    if (!detailsEl) return;
    if (snap) {
      detailsEl.style.setProperty("--sb-details-duration", "0ms");
    }
    if ("open" in detailsEl) {
      detailsEl.open = nextOpen;
    }
    const innerDetails = detailsEl.shadowRoot?.querySelector?.("details");
    if (innerDetails && innerDetails.open !== nextOpen) {
      innerDetails.open = nextOpen;
    }
    if (nextOpen) {
      detailsEl.setAttribute("open", "");
    } else {
      detailsEl.removeAttribute("open");
    }
    if (snap) {
      window.requestAnimationFrame(() => {
        detailsEl.style.removeProperty("--sb-details-duration");
      });
    }
  };

  const clearSettingsErrors = () => {
    const genErr = document.getElementById("settings-general-error");
    const advErr = document.getElementById("settings-advanced-error");
    if (genErr) {
      genErr.hidden = true;
      genErr.textContent = "";
    }
    if (advErr) {
      advErr.hidden = true;
      advErr.textContent = "";
    }
  };

  const showSettingsError = (scope, message, focusEl = null) => {
    clearSettingsErrors();
    const targetId =
      scope === "advanced"
        ? "settings-advanced-error"
        : "settings-general-error";
    const errEl = document.getElementById(targetId);
    if (errEl) {
      errEl.textContent = message;
      errEl.hidden = false;
    }
    if (scope === "advanced") {
      const advDetails = document.getElementById("settings-advanced-details");
      if (advDetails) {
        setDetailsOpen(advDetails, true, { snap: true });
      }
    }
    if (focusEl && typeof focusEl.focus === "function") {
      window.requestAnimationFrame(() => {
        focusEl.focus();
      });
    }
  };

  const syncInputValueWithSignal = (el, value, eventName = "input") => {
    if (!el || typeof value !== "string") return;
    if (el.value !== value) {
      el.value = value;
      el.dispatchEvent(new Event(eventName, { bubbles: true }));
    }
  };

  const resetSettingsFormToSaved = () => {
    const form = document.getElementById("fsrs-settings-form");
    if (!form) return;
    syncInputValueWithSignal(
      document.getElementById("settings-daily-new-limit"),
      form.dataset.currentDailyNewLimit ?? "",
      "input",
    );
    syncInputValueWithSignal(
      document.getElementById("settings-timezone"),
      form.dataset.currentTimezone ?? "UTC",
      "input",
    );
    syncInputValueWithSignal(
      document.getElementById("settings-recall-direction"),
      form.dataset.currentRecallDirection ?? "pl-to-en",
      "change",
    );
    syncInputValueWithSignal(
      document.getElementById("settings-retention"),
      form.dataset.currentRetention ?? "0.9",
      "input",
    );
    syncInputValueWithSignal(
      document.getElementById("settings-max-interval"),
      form.dataset.currentMaxInterval ?? "36500",
      "input",
    );
    const weightsEl = document.getElementById("settings-weights");
    syncInputValueWithSignal(
      weightsEl,
      form.dataset.currentWeights ?? "",
      "input",
    );
    weightsEl?.setCustomValidity?.("");
  };

  const openLearnerSettings = () => {
    const modal = document.getElementById("fsrs-settings-modal");
    if (!modal) return;
    settingsSubmitPending = null;
    clearSettingsErrors();
    resetSettingsFormToSaved();
    const advDetails = document.getElementById("settings-advanced-details");
    if (advDetails) {
      setDetailsOpen(advDetails, false, { snap: true });
    }
    if (typeof modal.show === "function") {
      modal.show();
    } else {
      modal.setAttribute("open", "");
    }
  };

  const validateLearnerSettingsForm = () => {
    const dailyEl = document.getElementById("settings-daily-new-limit");
    const tzEl = document.getElementById("settings-timezone");
    const retentionEl = document.getElementById("settings-retention");
    const maxIntEl = document.getElementById("settings-max-interval");
    const weightsEl = document.getElementById("settings-weights");

    const dailyRaw = (dailyEl?.value ?? "").trim();
    const dailyNum = Number(dailyRaw);
    if (
      !dailyRaw ||
      !Number.isFinite(dailyNum) ||
      !Number.isInteger(dailyNum) ||
      dailyNum < 0
    ) {
      return {
        valid: false,
        scope: "general",
        message: "Daily new-card limit must be a whole number of 0 or more.",
        focusEl: dailyEl,
      };
    }

    const tzRaw = (tzEl?.value ?? "").trim();
    if (!tzRaw) {
      return {
        valid: false,
        scope: "general",
        message: "Enter a valid IANA timezone (for example, UTC or Europe/Warsaw).",
        focusEl: tzEl,
      };
    }

    const retentionRaw = (retentionEl?.value ?? "").trim();
    const retentionNum = Number(retentionRaw);
    if (
      !retentionRaw ||
      !Number.isFinite(retentionNum) ||
      retentionNum < 0.7 ||
      retentionNum > 0.99
    ) {
      return {
        valid: false,
        scope: "advanced",
        message: "Desired retention must be a number between 0.70 and 0.99.",
        focusEl: retentionEl,
      };
    }

    const maxIntRaw = (maxIntEl?.value ?? "").trim();
    const maxIntNum = Number(maxIntRaw);
    if (
      !maxIntRaw ||
      !Number.isFinite(maxIntNum) ||
      !Number.isInteger(maxIntNum) ||
      maxIntNum < 1
    ) {
      return {
        valid: false,
        scope: "advanced",
        message: "Maximum interval must be a whole number of at least 1 day.",
        focusEl: maxIntEl,
      };
    }

    const weightsRaw = (weightsEl?.value ?? "").trim();
    if (weightsRaw) {
      const parts = weightsRaw.split(/[\s,]+/).map(Number);
      if (parts.length !== 21 || !parts.every(Number.isFinite)) {
        return {
          valid: false,
          scope: "advanced",
          message:
            "Enter exactly 21 numbers separated by commas or spaces, or leave blank for official FSRS-6 defaults.",
          focusEl: weightsEl,
        };
      }
    }

    return { valid: true };
  };

  const reconcileLearnerSettingsSubmit = () => {
    if (!settingsSubmitPending) return;
    if (Date.now() - settingsSubmitPending.atMs > PENDING_TTL_MS) {
      settingsSubmitPending = null;
      return;
    }

    const saveSeqEl = document.getElementById("study-settings-save-seq");
    const currentSeq = (saveSeqEl?.textContent || "").trim();
    if (currentSeq && currentSeq !== settingsSubmitPending.prevSeq) {
      settingsSubmitPending = null;
      clearSettingsErrors();
      const modal = document.getElementById("fsrs-settings-modal");
      if (modal && isModalOpen(modal)) {
        if (typeof modal.close === "function") {
          modal.close("submit");
        } else {
          modal.removeAttribute("open");
        }
      }
      return;
    }

    const errEl = document.getElementById("study-settings-server-error");
    const errText = (errEl?.textContent || "").trim();
    if (!errText) {
      settingsSubmitPending.sawErrCleared = true;
      return;
    }
    if (
      settingsSubmitPending.sawErrCleared ||
      errText !== settingsSubmitPending.prevErr
    ) {
      settingsSubmitPending = null;
      const modal = document.getElementById("fsrs-settings-modal");
      if (modal && isModalOpen(modal)) {
        const isTimezoneErr = /timezone|iana/i.test(errText);
        const focusEl = isTimezoneErr
          ? document.getElementById("settings-timezone")
          : /weight/i.test(errText)
            ? document.getElementById("settings-weights")
            : /retention/i.test(errText)
              ? document.getElementById("settings-retention")
              : document.getElementById("settings-max-interval");
        showSettingsError(
          isTimezoneErr ? "general" : "advanced",
          errText,
          focusEl,
        );
      }
    }
  };

  const renderHistoryNoteBox = (box, slug, noteText, editing) => {
    if (!box) return;
    const text = typeof noteText === "string" ? noteText : "";
    box.dataset.noteSlug = slug;
    box.dataset.noteValue = text;
    box.dataset.historyNoteEditing = editing ? "true" : "false";
    if (editing) {
      box.setAttribute("data-ignore-morph", "true");
    } else {
      box.removeAttribute("data-ignore-morph");
    }
    box.textContent = "";

    const heading = document.createElement("h3");
    heading.className = "study-back-heading";
    heading.textContent = "Personal note";
    box.appendChild(heading);

    if (!editing) {
      const display = document.createElement("div");
      display.dataset.historyNoteDisplay = "true";
      if (text.length > 0) {
        const p = document.createElement("p");
        p.className = "study-personal-note-text";
        p.dataset.historyNoteText = "true";
        p.textContent = text;
        display.appendChild(p);

        const actions = document.createElement("div");
        actions.className = "study-note-actions";

        const editBtn = document.createElement("button");
        editBtn.type = "button";
        editBtn.className = "lemma-btn lemma-btn-sm";
        editBtn.dataset.historyNoteAction = "edit";
        editBtn.textContent = "Edit note";
        actions.appendChild(editBtn);

        const clearBtn = document.createElement("button");
        clearBtn.type = "button";
        clearBtn.className = "lemma-btn lemma-btn-sm";
        clearBtn.dataset.historyNoteAction = "clear";
        clearBtn.textContent = "Clear note";
        actions.appendChild(clearBtn);

        display.appendChild(actions);
      } else {
        const cue = document.createElement("p");
        cue.className = "lemma-cue";
        cue.textContent = "Add a private mnemonic or reminder for this lemma.";
        display.appendChild(cue);

        const actions = document.createElement("div");
        actions.className = "study-note-actions";

        const addBtn = document.createElement("button");
        addBtn.type = "button";
        addBtn.className = "lemma-btn lemma-btn-sm";
        addBtn.dataset.historyNoteAction = "edit";
        addBtn.textContent = "Add personal note";
        actions.appendChild(addBtn);

        display.appendChild(actions);
      }
      box.appendChild(display);
      return;
    }

    const form = document.createElement("form");
    form.className = "study-note-form";
    form.dataset.historyNoteForm = "true";

    const notice = document.createElement("p");
    notice.className = "study-note-notice";
    notice.dataset.historyNoteVisibilityNotice = "true";
    notice.textContent = NOTE_VISIBILITY_NOTICE;
    form.appendChild(notice);

    const textarea = document.createElement("textarea");
    textarea.rows = 3;
    textarea.maxLength = NOTE_MAX_LENGTH;
    textarea.placeholder =
      "Write a private plain-text mnemonic or study reminder (up to 1,000 characters)...";
    textarea.setAttribute("aria-label", "Personal note");
    textarea.dataset.historyNoteInput = "true";
    textarea.value = text;
    form.appendChild(textarea);

    const actions = document.createElement("div");
    actions.className = "study-note-actions";

    const saveBtn = document.createElement("button");
    saveBtn.type = "submit";
    saveBtn.className = "lemma-btn lemma-btn-sm lemma-btn-primary";
    saveBtn.dataset.historyNoteSave = "true";
    saveBtn.textContent = "Save note";
    actions.appendChild(saveBtn);

    if (text.length > 0) {
      const clearBtn = document.createElement("button");
      clearBtn.type = "button";
      clearBtn.className = "lemma-btn lemma-btn-sm";
      clearBtn.dataset.historyNoteAction = "clear";
      clearBtn.textContent = "Clear note";
      actions.appendChild(clearBtn);
    }

    const cancelBtn = document.createElement("button");
    cancelBtn.type = "button";
    cancelBtn.className = "lemma-btn lemma-btn-sm";
    cancelBtn.dataset.historyNoteAction = "cancel";
    cancelBtn.textContent = "Cancel";
    actions.appendChild(cancelBtn);

    form.appendChild(actions);
    box.appendChild(form);
    textarea.focus();
  };

  const syncHistoryNotesForSlug = (
    slug,
    noteText,
    { forceCloseBox = null } = {},
  ) => {
    if (!slug) return;
    const text = typeof noteText === "string" ? noteText : "";
    notesBySlug.set(slug, text);
    const historyList = document.getElementById("study-stream-history");
    if (!historyList) return;
    historyList
      .querySelectorAll("[data-study-note-box]")
      .forEach((box) => {
        if (box.dataset.noteSlug !== slug) return;
        const shouldUpdate =
          box === forceCloseBox || box.dataset.historyNoteEditing !== "true";
        if (shouldUpdate) {
          renderHistoryNoteBox(box, slug, text, false);
        }
      });
  };

  const saveHistoryNote = (noteBox, slug, rawValue) => {
    if (!slug) return;
    const trimmed = typeof rawValue === "string" ? rawValue.trim() : "";
    pendingNoteSync.set(slug, { expected: trimmed, atMs: Date.now() });
    syncHistoryNotesForSlug(slug, trimmed, { forceCloseBox: noteBox });

    const bridge = document.getElementById("study-history-note-dispatch-btn");
    if (bridge) {
      api.pendingNoteSlug = slug;
      api.pendingNoteText = trimmed;
      bridge.dispatchEvent(
        new MouseEvent("click", { bubbles: true, cancelable: true }),
      );
    }
  };

  const summaryLabelForExtraDetails = (detailsEl, isOpen) =>
    isOpen
      ? detailsEl?.dataset?.summaryOpen || "Hide extra details"
      : detailsEl?.dataset?.summaryClosed || "Show more about this lemma";

  const syncAllExtraDetails = (
    nextOpen,
    { excludeEl = null, anchorEl = null } = {},
  ) => {
    const anchorTopBefore = anchorEl
      ? anchorEl.getBoundingClientRect().top
      : null;
    const snapped = [];

    syncingExtraDetails = true;
    try {
      document
        .querySelectorAll("sb-details[data-study-extra-details]")
        .forEach((el) => {
          const nextSummary = summaryLabelForExtraDetails(el, nextOpen);
          if (el.getAttribute("summary") !== nextSummary) {
            el.setAttribute("summary", nextSummary);
          }
          if (el === excludeEl) return;

          const currentOpen =
            typeof el.open === "boolean"
              ? el.open
              : el.hasAttribute("open");
          if (currentOpen !== nextOpen) {
            el.style.setProperty("--sb-details-duration", "0ms");
            snapped.push(el);
            if ("open" in el) {
              el.open = nextOpen;
            }
            const innerDetails = el.shadowRoot?.querySelector?.("details");
            if (innerDetails && innerDetails.open !== nextOpen) {
              innerDetails.open = nextOpen;
            }
            if (el.closest("#study-stream-history")) {
              if (nextOpen) {
                el.setAttribute("open", "");
              } else {
                el.removeAttribute("open");
              }
            }
          }
        });
    } finally {
      syncingExtraDetails = false;
    }

    if (anchorEl && anchorTopBefore !== null) {
      const delta = anchorEl.getBoundingClientRect().top - anchorTopBefore;
      if (Math.abs(delta) > 0.5) {
        window.scrollBy({ top: delta, behavior: "instant" });
      }
    }

    if (snapped.length > 0) {
      window.requestAnimationFrame(() => {
        for (const el of snapped) {
          el.style.removeProperty("--sb-details-duration");
        }
      });
    }
  };

  const syncServerExtraDetails = (app) => {
    if (!app) return;
    const serverOpen = app.dataset.expandCardBackDetails === "true";

    if (pendingExtraDetailsSync) {
      if (
        serverOpen === pendingExtraDetailsSync.expected ||
        Date.now() - pendingExtraDetailsSync.atMs > NOTE_SYNC_TTL_MS
      ) {
        pendingExtraDetailsSync = null;
        lastAppliedServerExtraDetails = serverOpen;
        localExtraDetailsPref = serverOpen;
      } else {
        syncAllExtraDetails(pendingExtraDetailsSync.expected);
        return;
      }
    }

    if (lastAppliedServerExtraDetails === null) {
      const initialOpen =
        !isAuthenticatedStudy(app) &&
        window.__lemmaStudyPreview?.isExpandCardBackDetailsChosen?.()
          ? Boolean(window.__lemmaStudyPreview.getExpandCardBackDetails())
          : serverOpen;
      lastAppliedServerExtraDetails = serverOpen;
      localExtraDetailsPref = initialOpen;
      if (initialOpen !== serverOpen) {
        syncAllExtraDetails(initialOpen);
      }
      return;
    }

    if (serverOpen !== lastAppliedServerExtraDetails) {
      lastAppliedServerExtraDetails = serverOpen;
      localExtraDetailsPref = serverOpen;
      syncAllExtraDetails(serverOpen);
    }
  };

  const persistExtraDetailsPreference = (app, nextOpen) => {
    if (isAuthenticatedStudy(app)) {
      pendingExtraDetailsSync = { expected: nextOpen, atMs: Date.now() };
      const bridge = document.getElementById("study-extra-details-dispatch-btn");
      if (bridge) {
        api.pendingExpandCardBackDetails = nextOpen;
        bridge.dispatchEvent(
          new MouseEvent("click", { bubbles: true, cancelable: true }),
        );
      }
      return;
    }
    window.__lemmaStudyPreview?.setExpandCardBackDetails?.(nextOpen);
    lastAppliedServerExtraDetails = nextOpen;
    if (app) {
      app.dataset.expandCardBackDetails = nextOpen ? "true" : "false";
    }
  };

  const syncActiveCardNoteIntoHistory = (app, activeCard) => {
    if (!isAuthenticatedStudy(app) || !activeCard) return;
    const noteBox = activeCard.querySelector("[data-study-note-box]");
    if (!noteBox) return;
    const slug = noteBox.dataset.noteSlug;
    if (!slug) return;
    const serverVal = noteBox.dataset.noteValue || "";

    const pending = pendingNoteSync.get(slug);
    if (pending) {
      if (
        serverVal === pending.expected ||
        Date.now() - pending.atMs > NOTE_SYNC_TTL_MS
      ) {
        pendingNoteSync.delete(slug);
      } else {
        return;
      }
    }

    if (notesBySlug.has(slug) && notesBySlug.get(slug) !== serverVal) {
      syncHistoryNotesForSlug(slug, serverVal);
    }
  };

  const waitingOnPreviewHydration = (app, activeCard) => {
    if (!app) return false;
    if (app.dataset.studyMode === "preview") {
      if (activeCard?.dataset?.previewPending === "true") return true;
      if (
        app.dataset.previewSynced !== "true" &&
        window.__lemmaStudyPreview?.hasPendingActivity?.()
      ) {
        return true;
      }
      return false;
    }
    if (app.dataset.studyMode === "authenticated") {
      const doneEl = document.getElementById("study-migration-done-flag");
      const migrationDone = doneEl && doneEl.textContent.trim() === "true";
      if (
        !migrationDone &&
        window.__lemmaStudyPreview?.hasMigratableActivity?.()
      ) {
        return true;
      }
    }
    return false;
  };

  const maybeLandOnActiveEnd = (app, activeCard, activeEl) => {
    if (hasLandedOnActive || !app || !activeEl) return;
    if (waitingOnPreviewHydration(app, activeCard)) return;

    hasLandedOnActive = true;
    const historyList = document.getElementById("study-stream-history");
    const hasVisibleHistory = Boolean(
      historyList && !historyList.hidden && historyList.children.length > 0,
    );
    if (hasVisibleHistory) {
      scrollToActiveTarget(activeEl, { focus: false, instant: true });
    }
  };

  const reconcile = () => {
    const app = getApp();
    if (!app) {
      hasLandedOnActive = false;
      settingsSubmitPending = null;
      ensureActiveObserver(null);
      ensureStickyObserver(null);
      return;
    }

    syncStickyHeight(app);
    ensureStickyObserver(app);
    reconcileLearnerSettingsSubmit();

    const activeCard = app.querySelector("#study-stream-active #study-card");
    const emptyEl = app.querySelector("#study-stream-active #study-empty");
    const activeEl = activeCard || emptyEl;

    const previewPending = activeCard?.dataset?.previewPending === "true";
    const activeSig = activeCard
      ? previewPending
        ? null
        : `card:${activeCard.dataset.studyCardKey || ""}`
      : emptyEl
        ? `empty:${emptyEl.dataset.caughtUp || "false"}`
        : null;

    syncActiveCardNoteIntoHistory(app, activeCard);
    syncServerExtraDetails(app);
    maybeLandOnActiveEnd(app, activeCard, activeEl);

    if (pendingCompleted) {
      if (Date.now() - pendingCompleted.createdAtMs > PENDING_TTL_MS) {
        pendingCompleted = null;
      } else if (
        activeSig &&
        activeSig !== `card:${pendingCompleted.fromCardKey}`
      ) {
        pendingCompleted = null;
        if (activeEl) {
          applyEntranceTransition(activeEl);
          scrollToActiveTarget(activeEl, {
            focus: true,
            announceMessage: activeCard
              ? "Next Study Card ready."
              : "All caught up for today.",
          });
        }
      }
    }

    if (pendingUnlockAdvance) {
      if (Date.now() - pendingUnlockAdvance.createdAtMs > PENDING_TTL_MS) {
        pendingUnlockAdvance = null;
      } else if (activeCard && !previewPending) {
        pendingUnlockAdvance = null;
        applyEntranceTransition(activeCard);
        scrollToActiveTarget(activeCard, {
          focus: true,
          announceMessage: "Next Study Card ready.",
        });
      }
    }

    ensureActiveObserver(app);
    updateJumpPopover(app);
  };

  const api = {
    pendingNoteSlug: "",
    pendingNoteText: "",
    pendingExpandCardBackDetails: false,
    openLearnerSettings,
    getHistoryCount: () =>
      document.querySelectorAll("#study-stream-history [data-study-history-card]")
        .length,
    getTransitionCatalog: () => [...TRANSITION_VARIANTS],
    jumpToCurrent: () => {
      const app = getApp();
      const activeEl = getActiveTarget(app);
      if (!activeEl) return;
      scrollToActiveTarget(activeEl, {
        focus: true,
        announceMessage:
          activeEl.id === "study-card"
            ? "Returned to current Study Card."
            : "Returned to caught-up summary.",
      });
    },
  };

  window.__lemmaStudyStream = api;

  document.addEventListener(
    "click",
    (evt) => {
      const app = getApp();
      if (!app) return;

      const completionBtn = evt.target?.closest?.(
        "#study-card button[data-completion-action]",
      );
      if (completionBtn) {
        const activeCard = completionBtn.closest("#study-card");
        const action = completionBtn.dataset.completionAction;
        if (activeCard && action && activeCard.dataset.studyCardKey) {
          window.__lemmaAudioController?.stopStudyPlayback?.();
          pendingUnlockAdvance = null;
          pendingCompleted = {
            fromCardKey: activeCard.dataset.studyCardKey,
            createdAtMs: Date.now(),
          };
        }
        return;
      }

      const unlockBtn = evt.target?.closest?.(
        "#study-empty button[data-study-unlock-action]",
      );
      if (unlockBtn) {
        pendingCompleted = null;
        pendingUnlockAdvance = { createdAtMs: Date.now() };
      }
    },
    true,
  );

  document.addEventListener(
    "submit",
    (evt) => {
      const settingsForm = evt.target?.closest?.("#fsrs-settings-form");
      if (settingsForm) {
        const verdict = validateLearnerSettingsForm();
        if (!verdict.valid) {
          evt.preventDefault();
          evt.stopImmediatePropagation();
          showSettingsError(verdict.scope, verdict.message, verdict.focusEl);
          return;
        }
        clearSettingsErrors();
        const saveSeqEl = document.getElementById("study-settings-save-seq");
        const errEl = document.getElementById("study-settings-server-error");
        const prevErr = (errEl?.textContent || "").trim();
        settingsSubmitPending = {
          prevSeq: (saveSeqEl?.textContent || "").trim(),
          prevErr,
          sawErrCleared: !prevErr,
          atMs: Date.now(),
        };
      }
    },
    true,
  );

  document.addEventListener("click", (evt) => {
    const jumpBtn = evt.target?.closest?.("#study-jump-current-btn");
    if (jumpBtn) {
      evt.preventDefault();
      api.jumpToCurrent();
      return;
    }

    const noteActionBtn = evt.target?.closest?.(
      "[data-study-history-card] [data-history-note-action]",
    );
    if (noteActionBtn) {
      evt.preventDefault();
      const noteBox = noteActionBtn.closest("[data-study-note-box]");
      if (!noteBox) return;
      const slug = noteBox.dataset.noteSlug || "";
      const action = noteActionBtn.dataset.historyNoteAction;
      const currentNote = notesBySlug.has(slug)
        ? notesBySlug.get(slug)
        : noteBox.dataset.noteValue || "";

      if (action === "edit") {
        renderHistoryNoteBox(noteBox, slug, currentNote, true);
      } else if (action === "cancel") {
        renderHistoryNoteBox(noteBox, slug, currentNote, false);
      } else if (action === "clear") {
        saveHistoryNote(noteBox, slug, "");
      }
    }
  });

  document.addEventListener("sb-toggle", (evt) => {
    if (syncingExtraDetails) return;
    const detailsEl = evt.target?.closest?.("sb-details[data-study-extra-details]");
    if (!detailsEl) return;
    const app = getApp();
    if (!app) return;

    const nextOpen = Boolean(evt.detail?.open ?? detailsEl.open);
    localExtraDetailsPref = nextOpen;
    detailsEl.setAttribute(
      "summary",
      summaryLabelForExtraDetails(detailsEl, nextOpen),
    );
    syncAllExtraDetails(nextOpen, { excludeEl: detailsEl, anchorEl: detailsEl });
    persistExtraDetailsPreference(app, nextOpen);
  });

  document.addEventListener("submit", (evt) => {
    const form = evt.target?.closest?.(
      "[data-study-history-card] form[data-history-note-form]",
    );
    if (!form) return;
    evt.preventDefault();
    const noteBox = form.closest("[data-study-note-box]");
    const input = form.querySelector("[data-history-note-input]");
    if (!noteBox || !input) return;
    const slug = noteBox.dataset.noteSlug || "";
    saveHistoryNote(noteBox, slug, input.value);
  });

  window.addEventListener(
    "scroll",
    () => {
      updateJumpPopover(getApp());
    },
    { passive: true },
  );

  window.addEventListener(
    "resize",
    () => {
      const app = getApp();
      syncStickyHeight(app);
      updateJumpPopover(app);
    },
    { passive: true },
  );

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
        "data-study-card-key",
        "data-preview-pending",
        "data-preview-synced",
        "data-caught-up",
        "data-note-value",
        "data-expand-card-back-details",
        "data-stream-has-history",
      ],
    });
    reconcile();
    if (window.customElements?.whenDefined) {
      window.customElements.whenDefined("sb-details").then(() => {
        const app = getApp();
        if (app && localExtraDetailsPref !== null) {
          syncAllExtraDetails(localExtraDetailsPref);
        }
      });
    }
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startObserver, { once: true });
  } else {
    startObserver();
  }
}
