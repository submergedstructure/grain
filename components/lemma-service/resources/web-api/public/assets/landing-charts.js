if (!window.__lemmaLandingChartsInitialized) {
  window.__lemmaLandingChartsInitialized = true;

  const PLOT = {
    left: 54,
    right: 656,
    top: 24,
    bottom: 266,
  };
  const PLOT_W = PLOT.right - PLOT.left;
  const PLOT_H = PLOT.bottom - PLOT.top;

  const parseChartData = (wrap) => {
    const raw = wrap?.dataset?.coverageChartJson;
    if (!raw) return null;
    try {
      const parsed = JSON.parse(raw);
      if (!parsed || !Array.isArray(parsed.points) || parsed.points.length === 0) return null;
      return parsed;
    } catch {
      return null;
    }
  };

  const findNearestPoint = (points, targetRank) => {
    let best = points[0];
    let bestDist = Math.abs(best.rank - targetRank);
    for (let i = 1; i < points.length; i += 1) {
      const dist = Math.abs(points[i].rank - targetRank);
      if (dist < bestDist) {
        best = points[i];
        bestDist = dist;
      }
    }
    return best;
  };

  const formatNumber = (n) => Number(n).toLocaleString("en-US");

  const pointCoords = (point, maxRank) => {
    const denom = Math.max(1, maxRank - 1);
    const xRatio = maxRank <= 1 ? 0 : (point.rank - 1) / denom;
    const x = PLOT.left + xRatio * PLOT_W;
    const y = PLOT.bottom - (Math.max(0, Math.min(100, point.coverage)) / 100) * PLOT_H;
    return { x, y };
  };

  const applySelectedRank = (wrap, targetRank) => {
    const data = parseChartData(wrap);
    if (!data) return;
    const point = findNearestPoint(data.points, targetRank);
    const maxRank = data.maxRank || 1000;
    const { x, y } = pointCoords(point, maxRank);

    wrap.dataset.selectedRank = String(point.rank);

    const crosshair = wrap.querySelector("#kwjp100-hover-line");
    const focusDot = wrap.querySelector("#kwjp100-hover-dot");
    const readout = wrap.querySelector("#kwjp100-chart-readout");
    const slider = wrap.querySelector("#kwjp100-rank-slider");

    if (crosshair) {
      crosshair.setAttribute("x1", x.toFixed(1));
      crosshair.setAttribute("x2", x.toFixed(1));
      crosshair.setAttribute("y1", y.toFixed(1));
      crosshair.setAttribute("y2", String(PLOT.bottom));
      crosshair.removeAttribute("hidden");
    }
    if (focusDot) {
      focusDot.setAttribute("cx", x.toFixed(1));
      focusDot.setAttribute("cy", y.toFixed(1));
      focusDot.removeAttribute("hidden");
    }
    if (slider && Number(slider.value) !== point.rank) {
      slider.value = String(point.rank);
    }
    if (readout) {
      const rankLabel = formatNumber(point.rank);
      const wordPart = point.lemma ? ` (${point.lemma})` : "";
      const plural = point.rank === 1 ? "lemma accounts" : "lemmas account";
      readout.textContent = `Rank #${rankLabel}${wordPart}: top ${rankLabel} ${plural} for ${point.formatted} of running everyday Polish words.`;
    }

    wrap.querySelectorAll("[data-coverage-milestone-btn]").forEach((btn) => {
      const rank = Number(btn.dataset.coverageMilestoneBtn);
      btn.setAttribute("aria-pressed", rank === point.rank ? "true" : "false");
    });
  };

  const rankFromPointerEvent = (wrap, svg, evt) => {
    const data = parseChartData(wrap);
    if (!data || !svg) return null;
    const rect = svg.getBoundingClientRect();
    if (!rect || rect.width <= 0) return null;
    const svgX = ((evt.clientX - rect.left) / rect.width) * 680;
    const clampedX = Math.max(PLOT.left, Math.min(PLOT.right, svgX));
    const ratio = (clampedX - PLOT.left) / PLOT_W;
    const maxRank = data.maxRank || 1000;
    return Math.round(1 + ratio * Math.max(0, maxRank - 1));
  };

  document.addEventListener("input", (evt) => {
    const slider = evt.target?.closest?.("#kwjp100-rank-slider");
    if (!slider) return;
    const wrap = slider.closest("[data-coverage-chart-wrap]");
    if (!wrap) return;
    applySelectedRank(wrap, Number(slider.value));
  });

  document.addEventListener("click", (evt) => {
    const btn = evt.target?.closest?.("[data-coverage-milestone-btn]");
    if (!btn) return;
    const wrap = btn.closest("[data-coverage-chart-wrap]");
    if (!wrap) return;
    evt.preventDefault();
    applySelectedRank(wrap, Number(btn.dataset.coverageMilestoneBtn));
  });

  document.addEventListener("pointermove", (evt) => {
    const svg = evt.target?.closest?.("#kwjp100-coverage-svg");
    if (!svg) return;
    const wrap = svg.closest("[data-coverage-chart-wrap]");
    if (!wrap) return;
    const rank = rankFromPointerEvent(wrap, svg, evt);
    if (rank !== null) {
      applySelectedRank(wrap, rank);
    }
  });

  document.addEventListener("click", (evt) => {
    const svg = evt.target?.closest?.("#kwjp100-coverage-svg");
    if (!svg) return;
    const wrap = svg.closest("[data-coverage-chart-wrap]");
    if (!wrap) return;
    const rank = rankFromPointerEvent(wrap, svg, evt);
    if (rank !== null) {
      applySelectedRank(wrap, rank);
    }
  });

  const initCharts = () => {
    document.querySelectorAll("[data-coverage-chart-wrap]").forEach((wrap) => {
      const initial = Number(wrap.dataset.selectedRank || 100);
      applySelectedRank(wrap, Number.isFinite(initial) ? initial : 100);
    });
  };

  window.__lemmaLandingCharts = {
    selectRank: (rank) => {
      const wrap = document.querySelector("[data-coverage-chart-wrap]");
      if (wrap) applySelectedRank(wrap, Number(rank));
    },
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", initCharts, { once: true });
  } else {
    initCharts();
  }
}
