for (const container of document.querySelectorAll(".dashboard-chart")) {
  const data = [...container.querySelectorAll("[data-label]")].map(node => ({
    label: node.dataset.label, total: Number(node.dataset.total), errors: Number(node.dataset.errors ?? 0)
  }));
  if (!window.echarts) continue;
  let chart;

  function draw() {
    if (!container.clientWidth) return;
    chart ??= echarts.init(container);
    const ink = getComputedStyle(document.body).color;
    const colors = ["#278ccb", "#db5c50", "#47a683", "#e7a641"];
    const levels = {INFO:colors[0], WARN:colors[3], ERROR:colors[1], CRITICAL:"#a63560", DEBUG:colors[2]};
    const kind = container.dataset.chart;
    chart.setOption(kind === "timeseries" ? {
      color: colors, textStyle: {color: ink}, tooltip: {trigger: "axis"},
      grid: {left: 46, right: 18, top: 36, bottom: 35},
      legend: {top: 3, textStyle: {color: ink}},
      xAxis: {type: "category", data: data.map(p => p.label), axisLabel: {color: ink, hideOverlap: true}},
      yAxis: {type: "value", minInterval: 1, axisLabel: {color: ink}},
      series: [
        {name: "전체", type: "line", data: data.map(p => p.total), showSymbol: false, smooth: 0.25, areaStyle: {opacity: 0.14}},
        {name: "오류", type: "bar", data: data.map(p => p.errors), barMaxWidth: 12}
      ]
    } : kind === "evaluation" ? {
      color: ["#278ccb"], tooltip: {trigger: "axis"}, grid: {left:132,right:32,top:12,bottom:32},
      xAxis: {type:"value",max:1,axisLabel:{color:ink}},
      yAxis: {type:"category",inverse:true,data:data.map(p => p.label),axisLabel:{color:ink}},
      series: [{name:"F1",type:"bar",data:data.map(p => p.total),label:{show:true,position:"insideRight",color:"#fff"}}]
    } : {
      color: colors, tooltip: {trigger: "item"}, textStyle: {color: ink},
      series: [{type: "pie", radius: ["54%", "78%"], label: {color: ink},
        data: data.map(p => ({name: p.label, value: p.total, itemStyle: {color:levels[p.label] ?? "#718793"}}))}]
    });
    chart.resize();
  }

  new ResizeObserver(draw).observe(container);
  new MutationObserver(draw).observe(document.documentElement, {attributes: true, attributeFilter: ["data-theme"]});
}

for (const filter of document.querySelectorAll("[data-event-filter]")) {
  const rows = filter.closest(".searchable-events").querySelectorAll("tbody tr");
  filter.addEventListener("input", () => {
    const term = filter.value.toLowerCase().trim();
    for (const row of rows) row.hidden = !row.textContent.toLowerCase().includes(term);
  });
}
