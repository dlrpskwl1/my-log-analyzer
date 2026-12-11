"use strict";
// Visual analysis tools: time x severity heatmap and stacked severity mix per source.
// All server text is written with textContent or drawn on the canvas; nothing is parsed as HTML.
(() => {
  const base = document.body.dataset.context || "";
  const root = document.documentElement;
  const LEVEL_COLORS = {
    light: {DEBUG: "#47a683", INFO: "#278ccb", WARN: "#e7a641", ERROR: "#db5c50", CRITICAL: "#a63560"},
    dark: {DEBUG: "#5cc39c", INFO: "#4aa8e8", WARN: "#f0b95a", ERROR: "#ef7468", CRITICAL: "#d65a8c"}
  };
  const RAMP = {light: ["#eef5fb", "#9cc8ea", "#2185d0", "#0b3f6b"], dark: ["#1f2a36", "#2c5d86", "#4aa8e8", "#cfe8ff"]};
  const STACK_ORDER = ["CRITICAL", "ERROR", "WARN", "INFO", "DEBUG"];
  const number = value => Number(value).toLocaleString("ko-KR");
  const percent = (part, whole) => whole ? (part * 100 / whole).toFixed(1) + "%" : "—";

  const make = (tag, text) => {
    const node = document.createElement(tag);
    if (text != null) node.textContent = String(text);
    return node;
  };
  // Tooltip content as DOM nodes, so device/source names can never become markup.
  const tip = lines => {
    const box = make("div");
    lines.forEach((line, index) => box.append(make(index ? "div" : "strong", line)));
    return box;
  };
  const theme = () => {
    const dark = root.dataset.theme === "dark";
    const style = getComputedStyle(root);
    return {
      dark, colors: LEVEL_COLORS[dark ? "dark" : "light"], ramp: RAMP[dark ? "dark" : "light"],
      ink: getComputedStyle(document.body).color,
      muted: style.getPropertyValue("--muted").trim() || "#556577",
      border: style.getPropertyValue("--border").trim() || "#dce1e7",
      surface: style.getPropertyValue("--canvas").trim() || "#fff"
    };
  };

  function dataTable(id, caption, headers, rows) {
    const table = make("table");
    table.className = "dense-table visual-table";
    table.id = id;
    table.append(make("caption", caption));
    const head = table.createTHead().insertRow();
    for (const title of headers) {
      const th = make("th", title);
      th.scope = "col";
      head.append(th);
    }
    const body = table.createTBody();
    for (const row of rows) {
      const tr = body.insertRow();
      row.forEach((value, index) => {
        const cell = make(index ? "td" : "th", value);
        if (!index) cell.scope = "row";
        tr.append(cell);
      });
    }
    return table;
  }

  function heatmapView(summary, view, palette) {
    const {buckets, counts} = summary.heatmap;
    const levels = summary.levels;
    const rowMax = levels.map((_, level) => Math.max(0, ...counts.map(column => column[level])));
    const overall = Math.max(0, ...rowMax);
    const byRow = view.scale === "row";
    const cells = [];
    counts.forEach((column, x) => column.forEach((count, y) => {
      cells.push([x, y, byRow ? (rowMax[y] ? count / rowMax[y] : 0) : count, count]);
    }));
    const detail = (x, y) => {
      const total = counts[x].reduce((sum, value) => sum + value, 0);
      return [buckets[x] + " KST부터 " + summary.bucketMinutes + "분", levels[y] + " " + number(counts[x][y]) + "건",
        "이 구간 전체 " + number(total) + "건 중 " + percent(counts[x][y], total)];
    };
    return {
      height: 320,
      label: "시간대별 심각도 히트맵. " + summary.from + "부터 " + summary.to + " KST까지 " + buckets.length +
        "개 구간. 최다 칸 " + number(overall) + "건. 자세한 값은 아래 표에 있습니다.",
      option: {
        textStyle: {color: palette.ink},
        tooltip: {position: "top", formatter: p => tip(detail(p.data[0], p.data[1]))},
        grid: {left: 76, right: 16, top: 8, bottom: 78},
        xAxis: {type: "category", data: buckets, axisTick: {show: false},
          axisLine: {lineStyle: {color: palette.border}}, axisLabel: {color: palette.muted, hideOverlap: true}},
        yAxis: {type: "category", data: levels, axisTick: {show: false},
          axisLine: {lineStyle: {color: palette.border}}, axisLabel: {color: palette.ink}},
        visualMap: {type: "continuous", dimension: 2, min: 0, max: byRow ? 1 : Math.max(1, overall),
          orient: "horizontal", left: "center", bottom: 4, itemHeight: 160, calculable: false,
          text: byRow ? ["행 최댓값", "0"] : [number(overall) + "건", "0건"],
          textStyle: {color: palette.muted}, inRange: {color: palette.ramp}},
        series: [{type: "heatmap", data: cells, progressive: 0,
          itemStyle: {borderColor: palette.surface, borderWidth: 2},
          emphasis: {itemStyle: {borderColor: palette.ink, borderWidth: 2}}}]
      },
      onClick: p => p.data ? detail(p.data[0], p.data[1]).join(" · ") : null,
      table: dataTable(view.tableId, "구간별 심각도 건수 (KST, " + summary.bucketMinutes + "분 단위)",
        ["구간 시작", ...levels, "합계"],
        buckets.map((bucket, x) => [bucket, ...counts[x].map(number), number(counts[x].reduce((a, b) => a + b, 0))]))
    };
  }

  function sourcesView(summary, view, palette) {
    const levels = summary.levels;
    const rows = summary.sources.rows;
    const share = view.unit === "share";
    const at = level => levels.indexOf(level);
    const describe = index => {
      const row = rows[index];
      return [row.label, "합계 " + number(row.total) + "건",
        ...STACK_ORDER.map(level => level + " " + number(row.counts[at(level)]) + "건 (" + percent(row.counts[at(level)], row.total) + ")")];
    };
    const top = rows.find(row => !row.other);
    return {
      height: Math.max(170, rows.length * 34 + 76),
      label: "수집원별 심각도 누적 막대. " + summary.sources.sourceCount + "개 수집원 중 " + rows.filter(r => !r.other).length +
        "개 표시." + (top ? " 최다 수집원 " + top.label + " " + number(top.total) + "건." : "") + " 자세한 값은 아래 표에 있습니다.",
      option: {
        aria: {enabled: true, label: {enabled: false}, decal: {show: view.decal}},
        textStyle: {color: palette.ink},
        legend: {top: 0, data: STACK_ORDER, textStyle: {color: palette.ink}},
        tooltip: {trigger: "axis", axisPointer: {type: "shadow"},
          formatter: params => tip(describe(Array.isArray(params) ? params[0].dataIndex : params.dataIndex))},
        grid: {left: 8, right: 24, top: 36, bottom: 8, containLabel: true},
        xAxis: {type: "value", max: share ? 100 : null, minInterval: share ? 0 : 1,
          splitLine: {lineStyle: {color: palette.border}},
          axisLabel: {color: palette.muted, formatter: share ? "{value}%" : value => number(value)}},
        yAxis: {type: "category", inverse: true, data: rows.map(row => row.label), axisTick: {show: false},
          axisLine: {lineStyle: {color: palette.border}},
          axisLabel: {color: palette.ink, width: 200, overflow: "truncate"}},
        series: STACK_ORDER.map(level => ({
          name: level, type: "bar", stack: "total", barMaxWidth: 22,
          itemStyle: {color: palette.colors[level], borderColor: palette.surface, borderWidth: 1},
          emphasis: {focus: "series"},
          data: rows.map(row => {
            const count = row.counts[at(level)];
            return share ? (row.total ? Number((count * 100 / row.total).toFixed(2)) : 0) : count;
          })
        }))
      },
      onClick: p => describe(p.dataIndex).join(" · "),
      table: dataTable(view.tableId, "수집원별 심각도 건수 (건수 내림차순, 상위 12개 + 기타)",
        ["수집원", ...STACK_ORDER, "합계", "ERROR+CRITICAL 비율"],
        rows.map(row => [row.label, ...STACK_ORDER.map(level => number(row.counts[at(level)])), number(row.total),
          percent(row.counts[at("ERROR")] + row.counts[at("CRITICAL")], row.total)]))
    };
  }

  function setup(tool) {
    const kind = tool.dataset.visualTool;
    const form = tool.querySelector("[data-visual-form]");
    const controls = tool.querySelector("[data-visual-view]");
    const scope = tool.querySelector("[data-visual-scope]");
    const chartBox = tool.querySelector("[data-visual-chart]");
    const detail = tool.querySelector("[data-visual-detail]");
    const tableBox = tool.querySelector("[data-visual-table]");
    const submit = form.querySelector("button[type=submit]");
    const initialDetail = detail.textContent;
    let chart = null;
    let summary = null;
    let sequence = 0;

    const viewState = () => ({
      tableId: tableBox.dataset.tableId,
      scale: controls.querySelector("input[name=scale]:checked")?.value || "all",
      unit: controls.querySelector("input[name=unit]:checked")?.value || "count",
      decal: Boolean(controls.querySelector("input[name=decal]")?.checked)
    });

    function render() {
      if (!summary) return;
      const empty = summary.counted === 0;
      chartBox.hidden = empty;
      controls.disabled = empty;
      if (empty) {
        chart?.clear();
        detail.textContent = "선택한 기간·수집원에 집계할 이벤트가 없습니다.";
        tableBox.replaceChildren();
        return;
      }
      const view = (kind === "heatmap" ? heatmapView : sourcesView)(summary, viewState(), theme());
      tableBox.replaceChildren(view.table);
      chartBox.setAttribute("aria-label", view.label);
      if (!window.echarts) {
        chartBox.hidden = true;
        detail.textContent = "차트 라이브러리를 불러오지 못해 표만 표시합니다.";
        return;
      }
      chartBox.style.height = view.height + "px";
      chart ??= echarts.init(chartBox);
      chart.off("click");
      chart.on("click", params => {
        const text = view.onClick(params);
        if (text) detail.textContent = text;
      });
      chart.setOption(view.option, {notMerge: true});
      chart.resize();
    }

    async function load() {
      const ticket = ++sequence;
      const fields = new FormData(form);
      const params = new URLSearchParams({kind, hours: fields.get("hours") || "24", source: fields.get("source") || ""});
      submit.disabled = true;
      tool.setAttribute("aria-busy", "true");
      scope.textContent = "조회 중…";
      try {
        const response = await fetch(base + "/ops/visual-summary?" + params, {headers: {Accept: "application/json"}});
        const body = await response.json().catch(() => ({}));
        if (!response.ok) throw Error(body.error || "요청 실패 · HTTP " + response.status);
        if (ticket !== sequence) return;
        summary = body;
        const parts = [summary.from + " ~ " + summary.to + " KST", summary.source,
          "집계 " + number(summary.counted) + "건 / 상한 " + number(summary.cap) + "건",
          summary.samples ? "실로그 + 합성" : "실로그만"];
        scope.textContent = parts.join(" · ");
        if (summary.capped) scope.append(make("strong",
          " · 상한에 도달해 최신 " + number(summary.cap) + "건만 집계했습니다. 오래된 구간은 실제보다 적습니다."));
        if (summary.unknownSeverity) scope.append(make("span",
          " · 표준 심각도가 아닌 " + number(summary.unknownSeverity) + "건은 제외했습니다."));
        detail.textContent = initialDetail;
        render();
      } catch (error) {
        if (ticket !== sequence) return;
        summary = null;
        chart?.clear();
        tableBox.replaceChildren();
        scope.textContent = error.message;
      } finally {
        if (ticket === sequence) {
          submit.disabled = false;
          tool.removeAttribute("aria-busy");
        }
      }
    }

    form.addEventListener("submit", event => { event.preventDefault(); load(); });
    controls.addEventListener("change", render);
    new ResizeObserver(() => chart?.resize()).observe(chartBox);
    new MutationObserver(render).observe(root, {attributes: true, attributeFilter: ["data-theme"]});
    load();
  }

  for (const tool of document.querySelectorAll("[data-visual-tool]")) setup(tool);
})();
