const base = document.body.dataset.context || "";
const csrf = document.querySelector('meta[name="csrf-token"]')?.content;
const csrfHeader = document.querySelector('meta[name="csrf-header"]')?.content || "X-CSRF-TOKEN";
const ops = (path, options = {}) => fetch(base + "/ops" + path, {
  ...options, headers: {...options.headers, ...(csrf && options.method === "POST" ? {[csrfHeader]: csrf} : {})}
}).then(async response => {
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw Error(body.error || "요청 실패 · HTTP " + response.status);
  }
  return response;
});
const post = (path, data) => ops(path, {method: "POST", headers: {"Content-Type": "application/json"}, body: JSON.stringify(data)});
const getJson = response => response.json();
const make = (tag, value) => {
  const item = document.createElement(tag);
  if (value != null) item.textContent = String(value);
  return item;
};
function table(headers, rows) {
  const result = make("table");
  result.className = "dense-table";
  const head = result.createTHead().insertRow();
  for (const title of headers) head.append(make("th", title));
  const body = result.createTBody();
  for (const row of rows) {
    const tr = body.insertRow();
    for (const value of row) {
      const td = tr.insertCell();
      if (value instanceof Node) td.append(value);
      else td.textContent = value ?? "—";
    }
  }
  sortTable(result);
  return result;
}
function sortTable(element) {
  const headers = [...element.querySelectorAll("thead th")];
  headers.forEach((head, index) => {
    const button = make("button", head.textContent + " ↕");
    button.type = "button";
    button.className = "table-sort";
    head.replaceChildren(button);
    button.onclick = () => {
      const ascending = head.getAttribute("aria-sort") !== "ascending";
      headers.forEach(item => item.removeAttribute("aria-sort"));
      head.setAttribute("aria-sort", ascending ? "ascending" : "descending");
      const body = element.tBodies[0];
      if (!body) return;
      [...body.rows].sort((a,b) => {
        const first = a.cells[index]?.dataset.sortValue ?? a.cells[index]?.textContent.trim() ?? "";
        const second = b.cells[index]?.dataset.sortValue ?? b.cells[index]?.textContent.trim() ?? "";
        return (ascending ? 1 : -1) * first.localeCompare(second,"ko",{numeric:true,sensitivity:"base"});
      }).forEach(row => body.append(row));
    };
  });
}
for (const item of document.querySelectorAll("[data-sortable]")) sortTable(item);
for (const button of document.querySelectorAll("[data-check-sources]")) {
  button.onclick = () => {
    for (const checkbox of button.closest("fieldset").querySelectorAll("input[type=checkbox]")) {
      checkbox.checked = button.dataset.checkSources === "true";
    }
  };
}
const formatTime = value => value ? new Intl.DateTimeFormat("ko-KR", {
  timeZone:"Asia/Seoul",year:"numeric",month:"2-digit",day:"2-digit",hour:"2-digit",minute:"2-digit",second:"2-digit",hourCycle:"h23"
}).format(new Date(value)) : "—";
const query = form => {
  const fields = new FormData(form);
  return {from:fields.get("from"),to:fields.get("to"),sources:fields.getAll("sources"),
    severity:fields.get("severity"),term:fields.get("term"),regex:fields.has("regex"),tool:fields.get("tool")};
};
function saveFile(blob, name) {
  const url=URL.createObjectURL(blob);
  const link=make("a");
  link.href=url;
  link.download=name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url),1000);
}
function errorIn(container, error) { container.replaceChildren(make("p",error.message)); }
const advanced = document.querySelector("[data-advanced]");
if (advanced) {
  const results=document.querySelector("[data-search-result]");
  advanced.onsubmit=async event => {
    event.preventDefault();
    try {
      const report=await post("/search",query(advanced)).then(getJson);
      results.replaceChildren(make("p",report.matched+"건 일치 · 화면 최대 500건"),
        table(["시간 KST","디바이스","수집원","심각도","메시지","데이터"],
          report.rows.map(row => [formatTime(row.time),row.host,row.source,row.severity,row.message,row.synthetic?"합성":"실로그"])));
    } catch(error){errorIn(results,error);}
  };
  advanced.querySelector("[data-export-search]").onclick=async () => {
    try {saveFile(await post("/search.csv",query(advanced)).then(res=>res.blob()),"myla-search.csv");}
    catch(error){errorIn(results,error);}
  };
}

function stream(container, choices) {
  let active=true;
  let timer;
  container.replaceChildren();
  const panels=choices.map(choice => {
    const [target,source]=choice.key.split("~");
    const panel=make("section");panel.className="live-panel";
    const lines=make("pre","수신 대기 중");
    panel.append(make("h3",choice.title),lines);
    container.append(panel);
    return {target,source,after:0,lines,buffer:[]};
  });
  async function pull(){
    if(!active) return;
    try {
      const result=await post("/live",panels.map(({target,source,after})=>({target,source,after}))).then(getJson);
      if(!active) return;
      for(let i=0;i<panels.length;i++){
        const panel=panels[i];
        for(const row of result[i]){
          panel.after=Math.max(panel.after,row.id);
          panel.buffer.push(formatTime(row.received)+" ["+row.severity+"] "+row.message);
        }
        if(panel.buffer.length>100) panel.buffer=panel.buffer.slice(-100);
        panel.lines.textContent=panel.buffer.length ? panel.buffer.join("\n") : "수신 대기 중";
        panel.lines.scrollTop=panel.lines.scrollHeight;
      }
    } catch(error) {if(active) for(const panel of panels) panel.lines.textContent=error.message;}
    if(active) timer=setTimeout(pull,5000);
  }
  pull();
  return () => {active=false;clearTimeout(timer);};
}
const liveForm=document.querySelector("[data-live-form]");
let stopGrid=()=>{};
if(liveForm) {
  const grid=document.querySelector("[data-live-grid]");
  liveForm.onsubmit=event=>{
    event.preventDefault();
    const selected=[...liveForm.querySelectorAll("input:checked")].map(node=>({key:node.value,title:node.dataset.title}));
    stopGrid();
    if(selected.length<1 || selected.length>4) {grid.textContent="수집원을 1개에서 4개까지 선택하세요.";return;}
    stopGrid=stream(grid,selected);
  };
  liveForm.querySelector("[data-stop-live]").onclick=()=>stopGrid();
}
const liveDialog=document.querySelector("#live-dialog");
let stopSingle=()=>{};
for(const button of document.querySelectorAll("[data-open-live]")){
  button.onclick=()=>{
    liveDialog.querySelector("[data-dialog-title]").textContent=button.dataset.title;
    liveDialog.showModal();
    stopSingle();
    stopSingle=stream(liveDialog.querySelector("[data-live-single]"),[{key:button.dataset.openLive,title:button.dataset.title}]);
  };
}
liveDialog?.addEventListener("close",()=>stopSingle());

const deviceDialog=document.querySelector("#device-dialog");
if(deviceDialog){
  const form=deviceDialog.querySelector("[data-device-form]");
  const list=form.querySelector("[data-device-sources]");
  const status=form.querySelector("[data-form-status]");
  function addSource(seed = {}) {
    const row=make("fieldset");
    row.className="source-editor";
    row.append(make("legend","로그 설정"));
    for(const [key,label,value,max] of [
      ["code","코드",seed.code,40],["label","표시 이름",seed.label,80],["path","디렉터리",seed.path,500],
      ["glob","파일명 / glob",seed.glob,200],["rotation","회전 정규식",seed.rotation,250]
    ]){
      const field=make("label",label);
      const input=make("input"); input.name=key; input.value=value || ""; input.maxLength=max;
      input.required=key==="code" || key==="label";
      field.append(input); row.append(field);
    }
    const format=make("label","형식"); const select=make("select");select.name="format";
    for(const value of ["AUTO","TEXT","SYSLOG","CSV","JSON","NDJSON"]){const op=make("option",value);op.value=value;select.append(op);}
    select.value=seed.format || "AUTO"; format.append(select); row.append(format);
    const active=make("label","활성"); const check=make("input");check.type="checkbox";check.name="enabled";
    check.checked=seed.enabled!==false; active.append(check);row.append(active);
    const remove=make("button","행 제거");remove.type="button";remove.onclick=()=>row.remove();row.append(remove);
    list.append(row);
  }
  function show(device={}) {
    form.reset();
    status.textContent="";
    for(const key of ["id","name","host","ip","network","group"]) form.elements[key].value=device[key] || (["network","group"].includes(key)?"Unclassified":"");
    list.replaceChildren();
    for(const source of device.sources || [{code:"gitlab-access",label:"GitLab access",path:"/var/log/gitlab/nginx",glob:"gitlab_access.log"}]) addSource(source);
    deviceDialog.querySelector("h2").textContent=device.id?"디바이스 수정":"신규 디바이스 등록";
    deviceDialog.showModal();
  }
  for(const button of document.querySelectorAll("[data-new-device]")) button.onclick=()=>show();
  for(const button of document.querySelectorAll("[data-edit-device]")) button.onclick=()=>show(JSON.parse(button.dataset.editDevice));
  form.querySelector("[data-add-source]").onclick=()=>addSource();
  form.onsubmit=async event=>{
    event.preventDefault();
    const body={};
    for(const key of ["id","name","host","ip","network","group"]) body[key]=form.elements[key].value || null;
    body.sources=[...list.children].map(row=>{
      const source={};
      for(const item of row.querySelectorAll("input,select")) source[item.name]=item.type==="checkbox"?item.checked:item.value;
      return source;
    });
    try {
      const answer=await post("/devices",body).then(getJson);
      if(answer.token){
        status.replaceChildren(make("strong","저장 완료 · 이 토큰은 한 번만 표시됩니다."),
          make("pre",answer.path+"?source=<로그코드>\nBearer "+answer.token));
        const done=make("button","목록 새로고침");done.type="button";done.onclick=()=>location.reload();status.append(done);
      } else location.reload();
    } catch(error){status.textContent=error.message;}
  };
}
for(const button of document.querySelectorAll("[data-device-state]")) button.onclick=async()=>{
  const remove=button.dataset.remove==="true";
  if(remove && !confirm("수집을 중단하고 활성 목록에서 제거합니다. 기존 로그는 보존됩니다. 계속하시겠습니까?")) return;
  try{
    await post("/devices/state",{target:button.dataset.deviceState,source:button.dataset.source || "",enabled:button.dataset.next==="true",remove});
    location.reload();
  }catch(error){alert(error.message);}
};
const classForm=document.querySelector("[data-classification]");
if(classForm) classForm.onsubmit=async event=>{
  event.preventDefault();
  try{await post("/classifications",Object.fromEntries(new FormData(classForm)));location.reload();}
  catch(error){alert(error.message);}
};

const alertDialog=document.querySelector("#alert-dialog");
for(const button of document.querySelectorAll("[data-alert-title]")) button.onclick=()=>{
  for(const name of ["brief","criteria","evidence","advice"]) alertDialog.querySelector("[data-"+name+"]").textContent=button.dataset["alert"+name[0].toUpperCase()+name.slice(1)];
  alertDialog.querySelector("[data-dialog-title]").textContent=button.dataset.alertTitle;
  alertDialog.showModal();
};
for(const button of document.querySelectorAll("[data-close-dialog]")) button.onclick=()=>button.closest("dialog").close();

for(const form of document.querySelectorAll("[data-manual-analysis]")){
  const result=form.parentElement.querySelector("[data-analysis-result]");
  const download=form.querySelector("[data-download-analysis]");
  let last;
  form.onsubmit=async event=>{
    event.preventDefault();
    try{
      const file=form.elements.file.files[0];
      let response;
      if(file){
        const body=new FormData();body.set("file",file);body.set("tool",form.elements.tool.value);
        response=await ops("/analyse/file",{method:"POST",body});
      } else response=await post("/analyse",query(form));
      last=await response.json();
      result.replaceChildren(make("p",last.count+"건 · "+last.from+" ~ "+last.to+" KST"));
      if(last.tool==="SEVERITY") result.append(table(["심각도","건수"],Object.entries(last.severity)));
      if(last.tool==="PATTERN") result.append(table(["메시지 패턴","건수"],last.patterns.map(row=>[row.pattern,row.count])));
      if(last.tool==="BURST"){
        result.append(table(["시간","장비","로그","오류","방법","어드바이스"],
          last.alerts.map(row=>[row.time,row.host,row.source,row.errors,row.methods,row.advice])));
        if(!last.alerts.length) result.append(make("p","기준을 충족한 이상 구간이 없습니다."));
      }
      download.hidden=false;
    }catch(error){last=null;download.hidden=true;errorIn(result,error);}
  };
  download.onclick=()=>{
    if(!last)return;
    const safe=value=>String(value).replace(/[<>|\r\n]/g," ");
    const lines=["# MY Log Analyzer","",last.tool+" · "+last.count+" events · "+last.from+" ~ "+last.to+" KST","",
      ...Object.entries(last.severity).map(([label,count])=>"- "+label+": "+count)];
    if(last.tool==="PATTERN")for(const row of last.patterns)lines.push("- "+safe(row.pattern)+": "+row.count);
    if(last.tool==="BURST")for(const row of last.alerts)lines.push("- "+safe(row.time+" "+row.host+" "+row.source+" "+row.methods+" "+row.advice));
    saveFile(new Blob([lines.join("\n")],{type:"text/markdown;charset=utf-8"}),"myla-analysis.md");
  };
}

// ---- Reports: report center list, detail links and visual comparison -------------------------------
// All report values are inserted with textContent / setAttribute on fixed attribute names; no HTML strings.
const SEVERITIES=["DEBUG","INFO","WARN","ERROR","CRITICAL"];
const SEVERITY_FILL={DEBUG:"#9aa3ad",INFO:"#4a7fbf",WARN:"#fbb315",ERROR:"#f18a59",CRITICAL:"#dc3c3d"};
const SVG_NS="http://www.w3.org/2000/svg";
const svgNode=(tag,attrs={})=>{
  const node=document.createElementNS(SVG_NS,tag);
  for(const [key,value] of Object.entries(attrs)) if(value!=null) node.setAttribute(key,String(value));
  return node;
};
const severityOf=level=>SEVERITIES.includes(level)?level:"INFO";
const reportPath=id=>base+"/ops/reports/"+encodeURIComponent(id);
function severityMark(level,attrs){
  const safe=severityOf(level);
  return svgNode("rect",{...attrs,class:"sev-"+safe,fill:SEVERITY_FILL[safe]});
}
function miniBar(counts){
  const total=SEVERITIES.reduce((sum,level)=>sum+(Number(counts?.[level])||0),0);
  const chart=svgNode("svg",{viewBox:"0 0 100 10",preserveAspectRatio:"none",class:"mini-bar",role:"img",
    "aria-label":total?SEVERITIES.map(level=>level+" "+(counts[level]||0)).join(", "):"이벤트 없음"});
  chart.append(svgNode("rect",{x:0,y:0,width:100,height:10,class:"track",fill:"#eef1f4"}));
  let x=0;
  for(const level of SEVERITIES){
    const width=total?(Number(counts[level])||0)*100/total:0;
    if(width>0){chart.append(severityMark(level,{x:x.toFixed(2),y:0,width:width.toFixed(2),height:10}));x+=width;}
  }
  const title=svgNode("title");title.textContent=total?SEVERITIES.map(level=>level+" "+(counts[level]||0)).join(" · "):"이벤트 없음";
  chart.append(title);
  return chart;
}
function trendChart(chart){
  const root=svgNode("svg",{viewBox:"0 0 640 220",class:"trend-chart",role:"img",
    "aria-label":chart.unit+" 단위 심각도별 누적 막대, 세로축 최대 "+chart.max+"건"});
  const grid=svgNode("g",{class:"grid"});
  for(const tick of chart.ticks){
    grid.append(svgNode("line",{x1:chart.left,x2:chart.right,y1:tick.y,y2:tick.y,stroke:"#e4e8ec"}));
    const label=svgNode("text",{x:chart.tickX,y:tick.y,dy:3,"text-anchor":"end",class:"axis","font-size":10});
    label.textContent=tick.label;grid.append(label);
  }
  root.append(grid);
  for(const column of chart.columns){
    const group=svgNode("g",{class:"column"+(column.pending?" pending":"")});
    const title=svgNode("title");title.textContent=column.tooltip;group.append(title);
    group.append(svgNode("rect",{x:column.x,y:column.top,width:column.width,height:column.plotHeight,class:"hit",fill:"transparent"}));
    if(column.pending) group.append(svgNode("rect",{x:column.x,y:column.top,width:column.width,height:column.plotHeight,
      class:"pending-mark",fill:"#f4f6f8",stroke:"#d9dee4","stroke-dasharray":"3 2"}));
    for(const segment of column.segments) group.append(severityMark(segment.level,{x:column.x,y:segment.y,width:column.width,height:segment.height}));
    if(column.label){
      const label=svgNode("text",{x:column.center,y:chart.labelY,"text-anchor":"middle",class:"axis","font-size":10});
      label.textContent=column.label;group.append(label);
    }
    root.append(group);
  }
  root.append(svgNode("line",{x1:chart.left,x2:chart.right,y1:chart.baseline,y2:chart.baseline,class:"baseline",stroke:"#9aa5b1"}));
  return root;
}
function legend(){
  const list=make("ul");list.className="legend";list.setAttribute("aria-label","범례");
  for(const level of SEVERITIES){
    const item=make("li");const swatch=make("span");swatch.className="swatch sev-"+level;swatch.setAttribute("aria-hidden","true");
    item.append(swatch," "+level);list.append(item);
  }
  const pending=make("li");const swatch=make("span");swatch.className="swatch pending-swatch";swatch.setAttribute("aria-hidden","true");
  pending.append(swatch," 미경과");list.append(pending);
  return list;
}
function listOf(tag,lines){const list=make(tag);list.className="report-list";for(const line of lines)list.append(make("li",line));return list;}
function verdict(detail){
  const box=make("div");box.className="verdict "+(["ALERT","WATCH","STABLE","NO_DATA"].includes(detail.assessment.code)?detail.assessment.code:"");
  const icon=make("span",{ALERT:"!",WATCH:"△",STABLE:"✓"}[detail.assessment.code] || "–");icon.className="verdict-icon";icon.setAttribute("aria-hidden","true");
  const text=make("div");text.append(make("strong","판정: "+detail.assessment.label)," "+detail.assessment.reason);
  box.append(icon,text);return box;
}
function reportCard(detail,tag,withTrend){
  const card=make("article");card.className="report-card";
  const heading=make("h3");const badge=make("span",tag);badge.className="tag";heading.append(badge," "+detail.report.title);card.append(heading);
  const meta=make("dl");meta.className="report-meta compact";
  for(const [label,value] of [["기간",detail.period],["길이",detail.duration],["유형·단계",detail.kindName+" · "+detail.stageName],
    ["생성",detail.created],["데이터",detail.report.includesSamples?"실로그 + 더미데이터":"실로그"],["이벤트",detail.total.toLocaleString("ko-KR")+"건"]]){
    const row=make("div");row.append(make("dt",label),make("dd",value));meta.append(row);
  }
  card.append(meta,verdict(detail));
  if(withTrend){
    card.append(make("p",detail.trendState));card.lastChild.className="report-hint";
    if(detail.trendAvailable){card.append(legend(),trendChart(detail.chart));}
    else{const none=make("div","추이 정보 없음 · 이 보고서에는 구간별 집계가 저장되어 있지 않아 합계만 비교합니다.");none.className="unavailable";none.setAttribute("role","note");card.append(none);}
  }
  return card;
}
function deltaTable(deltas){
  const rows=deltas.map(row=>{
    const label=make("span");const swatch=make("span");swatch.className="swatch sev-"+severityOf(row.level);swatch.setAttribute("aria-hidden","true");
    label.append(swatch," "+row.level+" · "+row.name);
    const bars=svgNode("svg",{viewBox:"0 0 100 14",preserveAspectRatio:"none",class:"diff-bar",role:"img",
      "aria-label":row.level+" 기준 "+row.before+"건, 비교 "+row.after+"건"});
    bars.append(svgNode("rect",{x:0,y:0,width:100,height:6,class:"track",fill:"#eef1f4"}),
      severityMark(row.level,{x:0,y:0,width:row.beforeWidth,height:6,opacity:.45}),
      svgNode("rect",{x:0,y:8,width:100,height:6,class:"track",fill:"#eef1f4"}),
      severityMark(row.level,{x:0,y:8,width:row.afterWidth,height:6}));
    const delta=row.delta>0?"▲ +"+row.delta:row.delta<0?"▼ "+row.delta:"0";
    return [label,bars,row.before,row.after,delta,row.change,row.beforeRate+" → "+row.afterRate];
  });
  const result=table(["심각도","기준(옅음) · 비교(진함)","기준","비교","차이","변화율","일평균 기준 → 비교"],rows);
  result.classList.add("report-table","diff");
  return result;
}
function renderComparison(container,data,params){
  const panel=make("div");panel.className="cmp-panel";
  const link=make("a","인쇄용 A4 비교 보고서 열기");link.href=base+"/ops/reports/compare/view?"+params;link.target="_blank";link.rel="noopener";
  const pair=make("div");pair.className="report-pair";
  pair.append(reportCard(data.before,"기준",true),reportCard(data.after,"비교",true));
  const hint=make("p","막대 길이는 두 보고서에서 가장 큰 심각도 건수를 100%로 한 상대 길이입니다. 추이 차트는 두 보고서가 같은 세로축을 사용합니다.");
  hint.className="report-hint";
  panel.append(link,make("h3","요약"),listOf("ul",data.findings),make("h3","심각도별 비교"),hint,deltaTable(data.deltas),
    make("h3","각 보고 기간의 추이"),pair,make("h3","해석과 권장 조치"),listOf("ol",data.actions),
    make("h3","데이터 기준과 한계"),listOf("ul",data.notes));
  container.replaceChildren(panel);
}

const reportList=document.querySelector("[data-report-list]");
const compareForm=document.querySelector("[data-compare-reports]");
async function refreshReports(){
  const rows=await ops("/reports").then(getJson);
  if(reportList) {
    reportList.replaceChildren();
    if(!rows.length){reportList.append(make("p","보고서가 없습니다. 기간을 선택해 생성하세요."));}
    else reportList.append(table(["생성일 KST","제목","유형","기간","이벤트","심각도 분포","추이","결재 단계","코멘트","동작"],
      rows.map(row=>{
        const view=make("a","보고서 보기");view.href=reportPath(row.id)+"/view";view.target="_blank";view.rel="noopener";
        view.className="report-detail-link";
        const link=make("a","Markdown");link.href=reportPath(row.id)+".md";
        const controls=make("div");controls.append(view," ",link);
        if(row.stage!=="APPROVED"){
          const btn=make("button",row.stage==="DRAFT"?"검토 요청":"승인");
          btn.type="button";btn.onclick=async()=>{
            const comment=prompt("코멘트를 입력하세요",row.comment || "");
            if(comment===null)return;
            try{await post("/reports/"+row.id+"/advance",{comment});await refreshReports();}catch(error){alert(error.message);}
          };
          controls.append(" ",btn);
        }
        const count=SEVERITIES.reduce((sum,level)=>sum+(Number(row.counts?.[level])||0),0);
        const trend=make("span",row.trend?"저장됨":"이전 형식 · 없음");
        trend.title=row.trend?"구간별 집계가 보고서에 저장되어 있습니다.":"추이 저장 이전에 생성된 보고서입니다. 합계만 표시됩니다.";
        return [formatTime(row.created),row.title,row.kind,formatTime(row.from)+" ~ "+formatTime(row.to),count,miniBar(row.counts),
          trend,row.stage,row.comment,controls];
      })));
  }
  if(compareForm) for(const select of compareForm.querySelectorAll("select")){
    const before=select.value;select.replaceChildren();
    for(const row of rows){const option=make("option",row.title+" · "+formatTime(row.created));option.value=row.id;select.append(option);}
    if(rows.some(row=>row.id===before)) select.value=before;
  }
}
const newReport=document.querySelector("[data-create-report]");
if(newReport) newReport.onsubmit=async event=>{
  event.preventDefault();
  try{await post("/reports",Object.fromEntries(new FormData(newReport)));await refreshReports();}
  catch(error){errorIn(reportList,error);}
};
if(compareForm) compareForm.onsubmit=async event=>{
  event.preventDefault();
  const result=document.querySelector("[data-report-diff]");
  try{
    const params=new URLSearchParams(new FormData(compareForm));
    const data=await ops("/reports/comparison?"+params).then(getJson);
    renderComparison(result,data,params.toString());
  }catch(error){errorIn(result,error);}
};
if(reportList || compareForm) refreshReports().catch(error=>errorIn(reportList || document.querySelector("[data-report-diff]"),error));
