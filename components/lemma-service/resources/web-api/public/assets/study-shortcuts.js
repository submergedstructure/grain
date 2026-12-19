if (!window.__lemmaStudyShortcutsInitialized) {
  window.__lemmaStudyShortcutsInitialized = true;

  const anyModalOpen = () => {
    const modals = document.querySelectorAll("sb-modal");
    for (const modal of modals) {
      if (modal.isOpen || modal.hasAttribute("open")) return true;
      const dialog = modal.shadowRoot?.querySelector("dialog");
      if (dialog && (dialog.open || dialog.matches(":modal"))) return true;
    }
    return false;
  };

  const isEditable = (target) => {
    if (!target || !(target instanceof Element)) return false;
    return Boolean(
      target.closest("input, textarea, select, [contenteditable='true'], [contenteditable='']"),
    );
  };

  const isVisible = (el) => {
    if (!el || el.hidden) return false;
    const style = window.getComputedStyle(el);
    return style.display !== "none" && style.visibility !== "hidden";
  };

  document.addEventListener("keydown", (evt) => {
    if (evt.defaultPrevented || evt.metaKey || evt.ctrlKey || evt.altKey) return;
    if (anyModalOpen() || isEditable(evt.target)) return;

    const card = document.querySelector("main#app #study-card");
    if (!card) return;

    const revealBtn = card.querySelector("#reveal-answer-btn");
    const back = card.querySelector("#study-card-back");

    if ((evt.code === "Space" || evt.key === "Enter") && isVisible(revealBtn)) {
      if (evt.target?.closest?.("button, a, sb-toggle, sb-details")) return;
      evt.preventDefault();
      revealBtn.click();
      return;
    }

    if (evt.key === "r" || evt.key === "R") {
      const playBtn = card.querySelector("[data-lemma-audio-play]");
      if (playBtn && isVisible(playBtn)) {
        evt.preventDefault();
        playBtn.click();
      }
      return;
    }

    if (isVisible(back)) {
      const ratingMap = {
        "1": "#rate-again",
        "2": "#rate-hard",
        "3": "#rate-good",
        "4": "#rate-easy",
      };
      const selector = ratingMap[evt.key];
      if (selector) {
        const btn = back.querySelector(selector);
        if (btn && isVisible(btn)) {
          evt.preventDefault();
          btn.click();
        }
      }
    }
  });
}
