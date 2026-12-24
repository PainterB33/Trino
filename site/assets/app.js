/* Trino site — fills figures from the repo's own JSON files so every
   number on the page comes from data, never hardcoded. Also drives the
   demo phone preview, the decorative waves and the mobile menu. */

const pct = (v, digits = 1) =>
  v == null ? "…" : (v * 100).toFixed(digits) + "%";

const setText = (id, text) => {
  const el = document.getElementById(id);
  if (el) el.textContent = text;
};

async function loadJson(url) {
  try {
    const res = await fetch(url, { cache: "no-cache" });
    if (!res.ok) return null;
    return await res.json();
  } catch {
    return null;
  }
}

function fillMetrics(m) {
  if (!m) return;
  setText("m-top3", pct(m.focal_test?.top3));
  setText("m-field", pct(m.field?.top3_accuracy));
  setText("m-fa", pct(m.rejection?.false_acceptance));
  setText("m-ece", m.calibration?.ece?.toFixed(4) ?? "…");
}

function fillModels(models) {
  const body = document.getElementById("models-tbody");
  if (!body || !models?.models) return;
  const fmt = (v) => pct(v);
  body.innerHTML = models.models
    .map(
      (r) => `
      <tr${r.model === "efficientnet-b0" ? ' class="winner"' : ""}>
        <th scope="row"><code>${r.run_id}</code></th>
        <td>${r.model === "baseline" ? "Baseline" : r.model === "cnn" ? "CNN" : "EfficientNet-B0"}</td>
        <td class="num">${fmt(r.top1)}</td>
        <td class="num">${fmt(r.top3)}</td>
        <td class="num">${fmt(r.f1_macro)}</td>
        <td class="num">${fmt(r.field_top3)}</td>
        <td class="num">${fmt(r.false_acceptance)}</td>
        <td class="num">${fmt(r.bird_coverage)}</td>
      </tr>`,
    )
    .join("");
}

async function fillDownload(cfg) {
  const video = document.querySelector(".video-panel video");
  const remote = cfg?.video_url;
  if (video) {
    video.src = remote && remote.startsWith("http") ? remote : "assets/demo.mp4";
    video.autoplay = true;
    video.loop = true;
    video.muted = false;
    video.defaultMuted = false;
    video.playsInline = true;

    const playPromise = video.play();
    if (playPromise !== undefined) {
      playPromise.catch(() => {
        const enableAudioAndPlay = () => {
          video.muted = false;
          video.play().catch(() => {});
          document.removeEventListener("click", enableAudioAndPlay);
          document.removeEventListener("touchstart", enableAudioAndPlay);
        };
        document.addEventListener("click", enableAudioAndPlay, { once: true });
        document.addEventListener("touchstart", enableAudioAndPlay, { once: true });
      });
    }
  }
  if (!cfg) return;
  setText("dl-version", cfg.version ?? "…");
  setText("dl-file", cfg.apk_file_name ?? "…");
  setText("dl-sha", cfg.apk_sha256 ?? "…");
  const btn = document.getElementById("dl-button");
  if (btn && cfg.apk_url) btn.href = cfg.apk_url;
  const repo = document.getElementById("repo-link");
  if (repo && cfg.repo_url) repo.href = cfg.repo_url;
}

/* ---------- decorative waves ---------- */

function buildWaves() {
  document.querySelectorAll(".wave").forEach((wave) => {
    for (let i = 0; i < 48; i++) {
      const span = document.createElement("span");
      const h = 4 + Math.abs(Math.sin(i * 0.91) * Math.sin(i * 0.19)) * 36;
      span.style.height = `${h}px`;
      wave.appendChild(span);
    }
  });
}

/* ---------- demo phone preview ---------- */

const DEMO_TEXT = {
  en: {
    title: "From song to species.",
    sub: "An interactive preview of the Android app.",
    play: "Play preview",
    next: "Next screen",
    screenOf: (i, n) => `Screen ${i + 1} / ${n}`,
    captionFallback: "Ready to listen",
  },
  es: {
    title: "Del canto a la especie.",
    sub: "Una vista interactiva de la app de Android.",
    play: "Ver recorrido",
    next: "Siguiente pantalla",
    screenOf: (i, n) => `Pantalla ${i + 1} / ${n}`,
    captionFallback: "Listo para escuchar",
  },
};

function initDemo() {
  const grid = document.getElementById("thumb-grid");
  const screen = document.getElementById("phone-screen");
  const caption = document.getElementById("phone-caption");
  const title = document.getElementById("demo-title");
  const sub = document.getElementById("demo-sub");
  const cycleBtn = document.getElementById("demo-cycle");
  if (!grid || !screen) return;

  const lang = document.documentElement.lang === "es" ? "es" : "en";
  const t = DEMO_TEXT[lang];
  const thumbs = [...grid.querySelectorAll(".thumb")];
  let current = 0;
  let timer = null;

  const labelOf = (thumb) =>
    (lang === "es" ? thumb.dataset.es : thumb.dataset.en) || thumb.dataset.en;

  function show(i) {
    current = (i + thumbs.length) % thumbs.length;
    const thumb = thumbs[current];
    const img = thumb.querySelector(".mini-screen img");
    screen.querySelectorAll("img").forEach((n) => n.remove());
    if (img) {
      const big = document.createElement("img");
      big.src = img.src;
      big.alt = "";
      screen.prepend(big);
    }
    thumbs.forEach((th, j) => {
      th.classList.toggle("active", j === current);
      th.setAttribute("aria-pressed", j === current ? "true" : "false");
    });
    if (caption) caption.textContent = labelOf(thumb);
    if (sub) sub.textContent = t.screenOf(current, thumbs.length);
    if (title) title.textContent = labelOf(thumb);
  }

  thumbs.forEach((thumb, i) => {
    thumb.addEventListener("click", () => {
      stopCycle();
      show(i);
    });
  });

  function startCycle() {
    if (timer) return;
    timer = setInterval(() => show(current + 1), 2200);
    if (cycleBtn) {
      cycleBtn.innerHTML = `<svg class="icon" width="18" height="18"><use href="#i-close"/></svg>${t.next}`;
    }
  }
  function stopCycle() {
    if (timer) clearInterval(timer);
    timer = null;
    if (cycleBtn) {
      cycleBtn.innerHTML = `<svg class="icon" width="18" height="18"><use href="#i-play"/></svg>${t.play}`;
    }
  }

  if (cycleBtn) {
    cycleBtn.addEventListener("click", () => (timer ? stopCycle() : startCycle()));
  }

  // Mark thumbnails whose image failed so they cannot be selected.
  grid.addEventListener(
    "error",
    (e) => {
      const img = e.target;
      if (!(img instanceof HTMLImageElement)) return;
      const thumb = img.closest(".thumb");
      if (thumb) {
        img.dataset.ok = "0";
        thumb.remove();
        thumbs.splice(thumbs.indexOf(thumb), 1);
        if (thumbs.length === 0) {
          grid.hidden = true;
          const hint = document.querySelector(".demo-hint");
          if (hint) hint.hidden = true;
        } else {
          show(Math.min(current, thumbs.length - 1));
        }
      } else if (img.closest(".phone-screen")) {
        img.remove();
      }
    },
    true,
  );

  show(0);
}

/* ---------- mobile menu ---------- */

function initMenu() {
  const btn = document.getElementById("menu-btn");
  const nav = document.getElementById("mobile-nav");
  if (!btn || !nav) return;
  const es = document.documentElement.lang === "es";
  const labels = es
    ? { open: "Abrir menú", close: "Cerrar menú" }
    : { open: "Open menu", close: "Close menu" };
  btn.addEventListener("click", () => {
    const open = nav.classList.toggle("open");
    btn.setAttribute("aria-expanded", open ? "true" : "false");
    btn.setAttribute("aria-label", open ? labels.close : labels.open);
    btn.querySelector("use")?.setAttribute("href", open ? "#i-close" : "#i-menu");
  });
  nav.querySelectorAll("a").forEach((a) =>
    a.addEventListener("click", () => {
      nav.classList.remove("open");
      btn.setAttribute("aria-expanded", "false");
      btn.querySelector("use")?.setAttribute("href", "#i-menu");
    }),
  );
}

/* ---------- graceful media degradation ---------- */

// Video listed in pending-assets.txt (demo.mp4) is not on the page yet;
// if it 404s, drop its panel so the page stays clean.
document.addEventListener(
  "error",
  (e) => {
    const t = e.target;
    if (t instanceof HTMLVideoElement) {
      const panel = t.closest(".video-panel");
      if (panel) panel.remove();
    }
  },
  true,
);

(async () => {
  buildWaves();
  initDemo();
  initMenu();
  const [metrics, models, config] = await Promise.all([
    loadJson("./data/metrics.json"),
    loadJson("./data/models.json"),
    loadJson("./config.json"),
  ]);
  fillMetrics(metrics);
  fillModels(models);
  fillDownload(config);
})();
