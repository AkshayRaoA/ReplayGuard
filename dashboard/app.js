"use strict";
(() => {
  const $ = id => document.getElementById(id);
  const pageSize = 15, maxBytes = 64 * 1024 * 1024;
  const reports = [];
  let current = -1, page = 0;
  const node = (tag, cls, value) => {
    const el = document.createElement(tag);
    if (cls) el.className = cls;
    if (value !== undefined) el.textContent = String(value);
    return el;
  };
  const count = n => Number.isSafeInteger(n) && n >= 0;
  const str = s => typeof s === "string";
  const object = o => o !== null && typeof o === "object" && !Array.isArray(o);
  const latency = x => object(x) && count(x.count) &&
    [x.medianMs, x.p95Ms].every(n => n === null || (typeof n === "number" && Number.isFinite(n) && n >= 0));
  const val = x => object(x) && typeof x.present === "boolean" &&
    (x.json === null || str(x.json)) && typeof x.truncated === "boolean";
  const severity = x => ["HIGH","MEDIUM","LOW"].includes(x);
  const allCounts = (o, names) => names.every(k => count(o[k]));
  function validate(r) {
    const run = r?.run;
    if (!object(r) || !object(run) || !str(run.id) || !str(run.baselineId) || !str(run.candidateId) ||
        !str(run.state) || !allCounts(run, ["total","successful","failed","skipped","durationMs","parallelism"]) ||
        run.successful + run.failed + run.skipped > run.total ||
        typeof r.passed !== "boolean" || !allCounts(r, ["regressedRequests","blockingRequests","comparisonFailures"]) ||
        r.blockingRequests > r.regressedRequests || r.regressedRequests > run.total ||
        !latency(r.baselineLatency) || !latency(r.candidateLatency) ||
        !Array.isArray(r.endpoints) || !Array.isArray(r.findings) || typeof r.detailsTruncated !== "boolean" ||
        !object(r.rules)) throw new Error("This is not a supported ReplayGuard regression.json report.");
    if (!r.endpoints.every(e => object(e) && str(e.method) && str(e.path) &&
      allCounts(e, ["total","regressed","failed","skipped"]) && latency(e.baseline) && latency(e.candidate)))
      throw new Error("Invalid endpoint metrics.");
    if (!r.findings.every(f => object(f) && count(f.sequence) && str(f.method) && str(f.path) &&
      (f.skipReason === null || str(f.skipReason)) && object(f.assessment) &&
      (f.assessment.highestSeverity === null || severity(f.assessment.highestSeverity)) &&
      typeof f.assessment.truncated === "boolean" && typeof f.assessment.comparisonFailure === "boolean" &&
      Array.isArray(f.assessment.differences) && f.assessment.differences.every(d => object(d) &&
        str(d.path) && str(d.category) && severity(d.severity) && val(d.baseline) && val(d.candidate))))
      throw new Error("Invalid regression finding data.");
    return r;
  }
  const fmt = n => n.toLocaleString("en-US");
  const ms = n => n === null ? "—" : n.toLocaleString("en-US", {maximumFractionDigits:2}) + " ms";
  function notify(message, error = false) {
    $("alert").replaceChildren(message ? node("div", "alert" + (error ? "" : " info"), message) : "");
  }
  function add(report, name, raw, example = false) {
    reports.push({report:validate(report), name, raw, example});
    current = reports.length - 1;
  }
  async function importFiles(files) {
    const errors = [];
    let loaded = 0;
    for (const file of files) {
      try {
        if (file.size > maxBytes) throw new Error("File exceeds 64 MiB import limit.");
        const raw = await file.text();
        add(JSON.parse(raw), file.name, raw);
        loaded++;
      } catch (err) { errors.push(file.name + ": " + err.message); }
    }
    if (loaded) render();
    notify([loaded ? "Imported " + loaded + " report(s)." : "", ...errors].filter(Boolean).join(" "), errors.length > 0);
  }
  function sample(failed = true) {
    const l = {count:0, medianMs:null, p95Ms:null};
    const r = {
      run:{id:"illustrative-run",sessionId:"illustrative-session",baselineId:"baseline-demo",candidateId:failed?"coupon-demo":"clean-demo",
        parallelism:4,state:"COMPLETE",durationMs:0,total:1,successful:1,failed:0,skipped:0},
      rules:{failAt:"HIGH",maxBlockingRequests:0},passed:!failed,regressedRequests:failed?1:0,blockingRequests:failed?1:0,
      comparisonFailures:0,baselineLatency:l,candidateLatency:l,detailsTruncated:false,
      endpoints:[{method:"POST",path:"/cart/price",total:1,regressed:failed?1:0,failed:0,skipped:0,baseline:l,candidate:l}],
      findings:failed?[{sequence:1,recordingId:"illustrative-recording",method:"POST",path:"/cart/price",skipReason:null,
        assessment:{highestSeverity:"HIGH",truncated:false,comparisonFailure:false,differences:[
          {category:"VALUE_CHANGED",severity:"HIGH",path:"/total",baseline:{present:true,json:"900",truncated:false},candidate:{present:true,json:"990",truncated:false}}
        ]}}]:[]
    };
    add(r,failed?"Illustrative coupon regression":"Illustrative clean run",null,true);
    render();
    notify("Illustrative example — import an actual report to inspect recorded results.");
  }
  function metric(name, value, hint, cls = "") {
    const el = node("div","metric");
    el.append(node("div","label",name),node("div","value "+cls,fmt(value)),node("div","hint",hint));
    return el;
  }
  function render() {
    $("empty").hidden = current >= 0;
    $("report").hidden = current < 0;
    if (current < 0) return;
    const entry = reports[current], r = entry.report, run = r.run;
    $("report-select").replaceChildren(...reports.map((x,i) => {
      const o = node("option","",x.name + (x.example ? " · EXAMPLE" : ""));
      o.value = i; return o;
    }));
    $("report-select").value = current;
    $("provenance").textContent = entry.example ? "Illustrative data · no measured timings" : "Imported report · " + entry.name;
    $("export").disabled = entry.example;
    $("gate").className = "status " + (r.passed ? "pass" : "fail");
    $("gate").textContent = r.passed ? "● GATE PASSED" : "● GATE FAILED";
    $("verdict").textContent = r.passed ? "Candidate passed configured gate" : "Candidate failed configured gate";
    $("summary").textContent = run.state + " · " + fmt(run.parallelism) + " workers · " +
      (entry.example ? "illustrative execution" : fmt(run.durationMs) + " ms run duration");
    ["baseline","candidate"].forEach(k => { $(k).textContent = run[k+"Id"]; $(k).title = run[k+"Id"]; });
    $("metrics").replaceChildren(
      metric("Total requests",run.total,"Reported run total"),
      metric("Successful replay pairs",run.successful,"Both upstream exchanges","good"),
      metric("Affected requests",r.regressedRequests,"Any reported regression",r.regressedRequests ? "warn" : ""),
      metric("Blocking requests",r.blockingRequests,"Configured severity threshold",r.blockingRequests ? "bad" : "good")
    );
    const outcomes = [["Successful",run.successful,"success"],["Failed",run.failed,"failed"],["Skipped",run.skipped,"skipped"]];
    const remaining = run.total - run.successful - run.failed - run.skipped;
    if (remaining) outcomes.push(["Unaccounted",remaining,"unaccounted"]);
    $("outcomes").replaceChildren(...outcomes.filter(x => x[1] > 0).map(x => {
      const el = node("div","segment s-"+x[2]);el.style.width=(x[1]/run.total*100)+"%";el.title=x[0]+": "+x[1];return el;
    }));
    $("outcomes").setAttribute("aria-label",outcomes.map(x=>x[0]+": "+x[1]).join(", "));
    $("outcome-key").replaceChildren(...outcomes.map(x=>{
      const el=node("span");el.append(node("i","swatch s-"+x[2]),node("b","",fmt(x[1])),document.createTextNode(x[0]));return el;
    }));
    $("latency").replaceChildren();
    for (const [key,label] of [["medianMs","Median latency"],["p95Ms","95th percentile"]]) {
      const b=r.baselineLatency[key],c=r.candidateLatency[key],max=Math.max(b??0,c??0,1);
      const group=node("div","latency-group");group.append(node("strong","",label));
      for (const [name,value] of [["Baseline",b],["Candidate",c]]) {
        const row=node("div","latency-row"),track=node("div","track"),bar=node("div","bar "+name.toLowerCase());
        bar.style.width=value===null?"0%":(value/max*100)+"%";track.append(bar);
        row.append(node("span","",name),track,node("b","",ms(value)));group.append(row);
      }
      $("latency").append(group);
    }
    $("metadata").textContent=JSON.stringify({run:r.run,rules:r.rules,comparisonFailures:r.comparisonFailures,detailsTruncated:r.detailsTruncated},null,2);
    $("affected-only").checked=false;$("search").value="";$("severity").value="ALL";page=0;
    renderEndpoints();renderFindings();
  }
  function renderEndpoints() {
    if (current < 0) return;
    const endpoints=reports[current].report.endpoints.filter(e=>!$("affected-only").checked||e.regressed>0)
      .slice().sort((a,b)=>b.regressed-a.regressed || a.path.localeCompare(b.path));
    const rows=endpoints.map(e=>{
      const row=node("tr"),route=node("td");route.append(node("span","method",e.method),node("code","",e.path));
      row.append(route,node("td","",fmt(e.total)),node("td",e.regressed?"warn":"",fmt(e.regressed)),
        node("td",e.failed?"bad":"",fmt(e.failed)),node("td","",fmt(e.skipped)),
        node("td","",ms(e.baseline.p95Ms)),node("td","",ms(e.candidate.p95Ms)));return row;
    });
    if (!rows.length) {const row=node("tr"),cell=node("td","empty-row","No matching endpoints");cell.colSpan=7;row.append(cell);rows.push(row);}
    $("endpoint-body").replaceChildren(...rows);
  }
  function valueBox(label,v,after=false) {
    const box=node("div","value-box"+(after?" after":""));
    // Keep original JSON strings intact: parsing numeric values would lose precision.
    const value=!v.present?"(missing)":v.json===null?"(unavailable)":v.json;
    box.append(node("span","",label+(v.truncated?" · TRUNCATED":"")),node("pre","",value));return box;
  }
  function findingCard(f) {
    const a=f.assessment, s=f.skipReason?"SKIPPED":a.highestSeverity??"UNCLASSIFIED";
    const card=node("details","finding"), head=node("summary");
    head.append(node("span","severity "+s,s),node("span","method",f.method),node("code","finding-path",f.path),
      node("span","sequence","#"+f.sequence+" · "+a.differences.length+" difference(s)"));card.append(head);
    if (f.skipReason) card.append(node("p","muted","Skip reason: "+f.skipReason));
    if (a.truncated||a.comparisonFailure) card.append(node("p","warning",[a.truncated?"Finding truncated.":"",a.comparisonFailure?"Comparison failed.":""].filter(Boolean).join(" ")));
    for (const d of a.differences) {
      const diff=node("div","diff"),title=node("div","diff-title"),values=node("div","values");
      title.append(node("span","severity "+d.severity,d.severity),node("code","",d.path||"(whole body)"),node("span","",d.category));
      values.append(valueBox("BASELINE",d.baseline),valueBox("CANDIDATE",d.candidate,true));diff.append(title,values);card.append(diff);
    }
    return card;
  }
  function renderFindings() {
    if (current<0) return;
    const r=reports[current].report, q=$("search").value.trim().toLowerCase(), sev=$("severity").value;
    $("truncated").hidden=!r.detailsTruncated;
    const filtered=r.findings.filter(f=>{
      const a=f.assessment;
      if (sev!=="ALL" && (sev==="SKIPPED"?!f.skipReason:a.highestSeverity!==sev)) return false;
      return !q||[f.method,f.path,f.skipReason??"",...a.differences.flatMap(d=>[d.path,d.category])].some(x=>x.toLowerCase().includes(q));
    });
    const pages=Math.max(1,Math.ceil(filtered.length/pageSize));page=Math.max(0,Math.min(page,pages-1));
    const cards=filtered.slice(page*pageSize,(page+1)*pageSize).map(findingCard);
    if(cards.length===1 && cards[0].tagName==="DETAILS") cards[0].open=true;
    $("finding-list").replaceChildren(...(cards.length?cards:[node("p","empty-row","No matching findings")]));
    $("findings-summary").textContent=fmt(filtered.length)+" displayed finding(s) match filters · "+fmt(r.regressedRequests)+" affected requests overall";
    $("page-info").textContent="Page "+(page+1)+" of "+pages;
    $("previous").disabled=page===0;$("next").disabled=page>=pages-1;
  }
  for (const id of ["import-top","browse"]) $(id).addEventListener("click",()=>$("file-input").click());
  $("file-input").addEventListener("change",e=>{const files=Array.from(e.target.files);e.target.value="";void importFiles(files);});
  window.addEventListener("dragover",e=>{if(e.dataTransfer.types.includes("Files")){e.preventDefault();$("empty").classList.add("drag");}});
  window.addEventListener("dragleave",e=>{if(!e.relatedTarget)$("empty").classList.remove("drag");});
  window.addEventListener("drop",e=>{if(e.dataTransfer.files.length){e.preventDefault();$("empty").classList.remove("drag");void importFiles(Array.from(e.dataTransfer.files));}});
  $("sample").addEventListener("click",()=>sample(true));
  $("sample-clean").addEventListener("click",()=>sample(false));
  $("report-select").addEventListener("change",e=>{current=Number(e.target.value);render();notify("");});
  $("remove").addEventListener("click",()=>{reports.splice(current,1);current=Math.min(current,reports.length-1);render();notify("");});
  $("export").addEventListener("click",()=>{
    const x=reports[current];if(!x||x.example)return;
    const a=node("a"),url=URL.createObjectURL(new Blob([x.raw],{type:"application/json"}));a.href=url;a.download=x.name;
    a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
  });
  $("affected-only").addEventListener("change",renderEndpoints);
  for (const id of ["search","severity"]) $(id).addEventListener(id==="search"?"input":"change",()=>{page=0;renderFindings();});
  $("previous").addEventListener("click",()=>{page--;renderFindings();});
  $("next").addEventListener("click",()=>{page++;renderFindings();});
  const demo = new URLSearchParams(window.location.search).get("demo");
  if (demo === "regression" || demo === "clean") sample(demo === "regression");
  document.querySelectorAll(".nav").forEach(a=>a.addEventListener("click",()=>{document.querySelectorAll(".nav").forEach(x=>x.classList.remove("active"));a.classList.add("active");}));
})();
