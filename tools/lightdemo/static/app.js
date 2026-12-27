const $ = (id) => document.getElementById(id);
let state = { id: null, chosen: [], preview: [], fps: 10, playing: false };

function setStatus(el, msg, err) {
  el.textContent = msg || "";
  el.className = "status" + (err ? " err" : "");
}

function swatch(hex, count) {  const d = document.createElement("div");
  d.className = "sw";
  d.style.background = hex;
  d.title = hex;
  if (count) d.textContent = count;
  return d;
}

function renderChosen() {
  const box = $("chosen");
  box.innerHTML = "";
  state.chosen.forEach((hex, i) => {
    const s = swatch(hex, i + 1);
    s.style.color = "#fff";
    s.style.textAlign = "center";
    s.style.lineHeight = "34px";
    s.style.fontSize = "13px";
    s.onclick = () => { state.chosen.splice(i, 1); syncPalette(); renderChosen(); };
    box.appendChild(s);
  });
}

function syncPalette() {
  document.querySelectorAll("#palette .sw").forEach((el) => {
    el.classList.toggle("on", state.chosen.includes(el.dataset.hex));
  });
}

function addColor(hex) {
  hex = hex.toUpperCase();
  if (!hex.startsWith("#")) hex = "#" + hex;
  if (!/^#[0-9A-F]{6}$/.test(hex)) return;
  if (!state.chosen.includes(hex)) state.chosen.push(hex);
  syncPalette();
  renderChosen();
}

$("analyze").onclick = async () => {
  const f = $("audio").files[0];
  if (!f) { setStatus($("status"), "先选一首歌", true); return; }
  const fd = new FormData();
  fd.append("audio", f);
  if ($("image").files[0]) fd.append("image", $("image").files[0]);
  fd.append("lyrics", $("lyrics").value || "");
  $("analyze").disabled = true;
  setStatus($("status"), "分析中… 歌曲越长越慢，请稍等");
  try {
    const r = await fetch("/api/analyze", { method: "POST", body: fd });
    const j = await r.json();
    if (!r.ok) throw new Error(j.error || "分析失败");
    state.id = j.id;
    state.chosen = [];
    $("pick").classList.remove("hidden");
    $("durline").textContent = `${j.name} · ${j.duration}s · ${j.sections.length} 个段落`;
    const pal = $("palette");
    pal.innerHTML = "";
    (j.palette.length ? j.palette : ["#66CCFF", "#FF2200", "#FFD700", "#7B2FFF", "#00FF88", "#FF69B4"])
      .forEach((hex) => {
        const s = swatch(hex);
        s.dataset.hex = hex.toUpperCase();
        s.onclick = () => addColor(hex);
        pal.appendChild(s);
      });
    setStatus($("status"), "分析好了，下面选颜色");
    $("pick").scrollIntoView({ behavior: "smooth" });
  } catch (e) {
    setStatus($("status"), "出错：" + e.message, true);
  } finally {
    $("analyze").disabled = false;
  }
};

$("addcolor").onclick = () => addColor($("custom").value);
$("clearcolor").onclick = () => { state.chosen = []; syncPalette(); renderChosen(); };

$("gen").onclick = async () => {
  if (!state.id) return;
  if (!state.chosen.length) { setStatus($("gstatus"), "至少选一个颜色", true); return; }
  $("gen").disabled = true;
  const useai = $("useai").checked;
  setStatus($("gstatus"), useai ? "AI 设计中…" : "生成中…");
  try {
    const r = await fetch("/api/generate", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ id: state.id, colors: state.chosen, use_ai: useai }),
    });
    const j = await r.json();
    if (!r.ok) throw new Error(j.error || "生成失败");
    state.preview = j.preview;
    state.fps = j.fps || 10;
    state.playing = false;
    $("play").textContent = "▶";
    $("audioel").src = "/api/audio/" + state.id;
    $("dl").href = j.csv_url;
    $("dl").textContent = `下载 csv (${j.frames} 帧${j.used_ai ? " · AI" : " · 规则"})`;
    const list = $("seclist");
    list.innerHTML = "";
    j.sections.forEach((s) => {
      const row = document.createElement("div");
      const dot = document.createElement("span");
      dot.className = "dot";
      dot.style.background = s.color;
      row.appendChild(dot);
      const mm = (t) => `${Math.floor(t / 60)}:${String(Math.floor(t % 60)).padStart(2, "0")}`;
      row.appendChild(document.createTextNode(
        `${mm(s.t0)}–${mm(s.t1)}  ${s.mode}/${s.flash}  ${s.emotion}`));
      list.appendChild(row);
    });
    $("result").classList.remove("hidden");
    setStatus($("gstatus"), "好了");
    $("result").scrollIntoView({ behavior: "smooth" });
  } catch (e) {
    setStatus($("gstatus"), "出错：" + e.message, true);
  } finally {
    $("gen").disabled = false;
  }
};

$("play").onclick = () => {
  const a = $("audioel");
  if (a.paused) { a.play(); } else { a.pause(); }
};
$("audioel").addEventListener("play", () => { $("play").textContent = "❚❚"; state.playing = true; tick(); });
$("audioel").addEventListener("pause", () => { $("play").textContent = "▶"; state.playing = false; });

// 只在网页预览里提亮（gamma），不改生成的灯效数据；黑色仍然是黑色
function brighten(hex, gamma) {
  const n = parseInt(hex, 16);
  const f = (c) => Math.round(255 * Math.pow(c / 255, gamma));
  return ((f((n >> 16) & 255) << 16) | (f((n >> 8) & 255) << 8) | f(n & 255))
    .toString(16).padStart(6, "0").toUpperCase();
}

function tick() {
  const a = $("audioel");
  if (state.preview.length) {
    let i = Math.floor(a.currentTime * state.fps);
    if (i >= state.preview.length) i = state.preview.length - 1;
    if (i < 0) i = 0;
    const disp = brighten(state.preview[i], 0.55);
    $("colorbox").style.background = "#" + disp;
    $("hex").textContent = "#" + disp;
    $("clock").textContent = a.currentTime.toFixed(1) + "s";
  }
  if (state.playing) requestAnimationFrame(tick);
}
