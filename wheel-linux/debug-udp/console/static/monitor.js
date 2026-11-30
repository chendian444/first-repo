/* Cubli 状态监视页面：轮询 /api/mon，更新数值表与曲线，控制录制 */
(function () {
  "use strict";

  const $ = (sel) => document.querySelector(sel);
  const COLORS = ["#38e1d0", "#4b8bff", "#f5a524"];

  let channels = [];      // [{key,label,unit}]
  let latest = {};        // 最近一次通道值
  let lastHist = null;    // 最近一次历史数据
  let recActive = false;

  /* ---------------- 通用请求 ---------------- */
  async function api(path, body) {
    const opt = body
      ? { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }
      : {};
    const r = await fetch(path, opt);
    return r.json();
  }

  /* ---------------- 曲线绘制 ---------------- */
  function drawChart(canvas, series, tArr) {
    if (!canvas) return;
    const dpr = window.devicePixelRatio || 1;
    const w = canvas.clientWidth || 400;
    const h = canvas.clientHeight || 170;
    if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
      canvas.width = Math.round(w * dpr);
      canvas.height = Math.round(h * dpr);
    }
    const ctx = canvas.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);

    // 背景网格
    ctx.strokeStyle = "rgba(34,48,74,.9)";
    ctx.lineWidth = 1;
    for (let i = 1; i < 4; i++) {
      const y = (h * i) / 4;
      ctx.beginPath();
      ctx.moveTo(0, y);
      ctx.lineTo(w, y);
      ctx.stroke();
    }

    const n = tArr ? tArr.length : 0;
    if (!n) return;

    // 计算纵轴范围
    let mn = Infinity, mx = -Infinity;
    series.forEach((s) => {
      s.data.forEach((v) => {
        if (v < mn) mn = v;
        if (v > mx) mx = v;
      });
    });
    if (!isFinite(mn) || !isFinite(mx)) return;
    if (mx - mn < 1e-6) { mx += 1; mn -= 1; }
    const pad = (mx - mn) * 0.1;
    mn -= pad; mx += pad;

    const X = (i) => (n <= 1 ? 0 : (i / (n - 1)) * (w - 2) + 1);
    const Y = (v) => h - 2 - ((v - mn) / (mx - mn)) * (h - 6);

    // 零线
    if (mn < 0 && mx > 0) {
      ctx.strokeStyle = "rgba(143,163,191,.35)";
      ctx.beginPath();
      ctx.moveTo(0, Y(0));
      ctx.lineTo(w, Y(0));
      ctx.stroke();
    }

    series.forEach((s, si) => {
      ctx.strokeStyle = COLORS[si % COLORS.length];
      ctx.lineWidth = 1.6;
      ctx.beginPath();
      s.data.forEach((v, i) => {
        const x = X(i), y = Y(v);
        if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
      });
      ctx.stroke();
    });

    // 纵轴极值标注
    ctx.fillStyle = "rgba(143,163,191,.85)";
    ctx.font = "10px Consolas,monospace";
    ctx.fillText(mx.toFixed(2), 4, 12);
    ctx.fillText(mn.toFixed(2), 4, h - 4);
  }

  function renderCharts(hist) {
    if (!hist || !hist.n) return;
    const ch = hist.ch;
    drawChart($("#cvGyro"), [
      { data: ch.gx }, { data: ch.gy }, { data: ch.gz },
    ], hist.ts);
    drawChart($("#cvRpm"), [
      { data: ch.m1 }, { data: ch.m2 }, { data: ch.m3 },
    ], hist.ts);
    drawChart($("#cvIq"), [
      { data: ch.iq1 }, { data: ch.iq2 }, { data: ch.iq3 },
    ], hist.ts);
    drawChart($("#cvPid"), [
      { data: ch.pid1 }, { data: ch.pid2 }, { data: ch.pid3 },
    ], hist.ts);
  }

  /* ---------------- 数值表 ---------------- */
  function buildGrid(info) {
    const box = $("#chGrid");
    box.innerHTML = "";
    info.forEach((it) => {
      const d = document.createElement("div");
      d.className = "chcell";
      d.innerHTML =
        '<div class="nm"><span>' + it.label + '</span><span>' + it.unit + '</span></div>' +
        '<div class="val" id="ch_' + it.key + '">0</div>';
      box.appendChild(d);
    });
  }

  function updateValues(v) {
    channels.forEach((it) => {
      const el = document.getElementById("ch_" + it.key);
      if (!el) return;
      const x = v[it.key];
      el.textContent = (typeof x === "number")
        ? (Math.abs(x) >= 100 ? x.toFixed(1) : x.toFixed(3))
        : "0";
    });
  }

  /* ---------------- 状态刷新 ---------------- */
  function setPill(el, text, cls) {
    if (!el) return;
    el.textContent = text;
    el.className = "pill" + (cls ? " " + cls : "");
  }

  async function poll() {
    let d;
    try {
      d = await api("/api/mon");
    } catch (e) {
      setPill($("#pillLink"), "LINK 断开", "bad");
      return;
    }

    if (!channels.length && d.info) {
      channels = d.info;
      buildGrid(channels);
      if (!recActive && d.default_dir) $("#inDir").value = d.default_dir;
    }

    latest = d.latest || {};
    updateValues(latest);

    const age = d.age_ms;
    const online = d.rx > 0 && age >= 0 && age < 2000;
    setPill($("#pillLink"), online ? ("LINK " + age + " ms") : "LINK 无数据",
      online ? "on" : "bad");
    setPill($("#pillHz"), (d.hz || 0) + " Hz", d.hz > 0 ? "on" : "");
    $("#kvHz").textContent = (d.hz || 0) + " Hz";
    $("#kvAge").textContent = "age " + (age < 0 ? "—" : age + " ms");
    $("#kvSrc").textContent = d.src || "—";
    $("#kvSeq").textContent = d.seq || 0;
    $("#kvValid").textContent = d.valid ? "是" : "否";
    $("#kvUp").textContent = ((d.up_ms || 0) / 1000).toFixed(1) + " s";
    $("#kvRx").textContent = d.rx || 0;
    $("#kvBad").textContent = d.bad || 0;

    const rec = d.rec || {};
    recActive = !!rec.active;
    setPill($("#pillRec"), recActive ? "录制中" : "未录制", recActive ? "on" : "");
    $("#kvRecState").textContent = recActive ? "录制中" : "未录制";
    $("#kvRecRows").textContent = rec.rows || 0;
    $("#kvRecTime").textContent = (rec.elapsed || 0).toFixed(1) + " s";
    $("#kvRecPath").textContent = "文件：" + (rec.path || "—") +
      (rec.err ? "  (错误: " + rec.err + ")" : "");
    $("#btnRecStart").disabled = recActive;
    $("#btnRecStop").disabled = !recActive;

    lastHist = d.hist;
    renderCharts(lastHist);
  }

  /* ---------------- 事件 ---------------- */
  function bind() {
    $("#btnRecStart").addEventListener("click", async () => {
      const r = await api("/api/mon/rec/start", { dir: $("#inDir").value || "" });
      if (!r.ok) alert("开启录制失败：" + (r.msg || "unknown"));
      poll();
    });

    $("#btnRecStop").addEventListener("click", async () => {
      const r = await api("/api/mon/rec/stop", {});
      if (!r.ok) alert("结束录制失败：" + (r.msg || "unknown"));
      poll();
    });

    $("#btnRecSave").addEventListener("click", () => {
      localStorage.setItem("cubli_rec_dir", $("#inDir").value || "");
      alert("目录已保存在本页（开始录制时生效）");
    });

    const saved = localStorage.getItem("cubli_rec_dir");
    if (saved) $("#inDir").value = saved;

    window.addEventListener("resize", () => {
      if (lastHist) renderCharts(lastHist);
    });
  }

  bind();
  setInterval(poll, 500);
  poll();
})();
