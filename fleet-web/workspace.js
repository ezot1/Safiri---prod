const el=id=>document.getElementById(id);
const esc=value=>String(value??"").replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
const title=s=>s[0].toUpperCase()+s.slice(1);
const paths={
  Pilot:"M3 21V3h16l-4 5 4 5H3",
  Finance:"M3 5h18v14H3z M3 10h18 M6 15h5",
  Reports:"M4 20h16 M6 16v-4 M12 16V5 M18 16V9",
  Overview:"M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z",
  Registry:"M3 21v-3q0-5 7-5t7 5v3M10 3a4 4 0 1 0 .01 0M17 8h6m-3-3v6",
  Readiness:"M12 2l9 4v6q0 6-9 10-9-4-9-10V6z M7 12l3 3 6-6",
  Dispatch:"M4 18V6q0-3 3-3h10q3 0 3 3v12zM4 12h16M7 15h2m6 0h2M6 18v4m12-4v4",
  Incidents:"M12 3l10 18H2z M12 9v5m0 2v2"
};
const button=(label,action,id="",cls="outline")=>`<button type="button" class="${cls}" data-action="${action}" data-id="${esc(id)}">${esc(label)}</button>`;
const card=(label,body,cls="")=>`<article class="${cls}"><h2>${esc(label)}</h2>${body}</article>`;
const field=(key,label=title(key),type="text",extra="")=>`<label>${esc(label)}<input required name="${key}" type="${type}" ${extra}></label>`;
const select=(key,label,rows,prop="name")=>`<label>${label}<select name="${key}" required><option value="">Select…</option>${rows.map(r=>`<option value="${esc(r.id)}">${esc(r[prop])}</option>`).join("")}</select></label>`;
const form=(action,fields,submit,id="")=>`<form data-op="${action}" data-id="${esc(id)}">${fields}<button>${esc(submit)}</button></form>`;
const table=(heads,rows)=>rows.length?`<div class="scroll"><table><thead><tr>${heads.map(h=>"<th>"+esc(h)+"</th>").join("")}</tr></thead><tbody>${rows.map(row=>"<tr>"+row.map(v=>"<td>"+esc(v)+"</td>").join("")+"</tr>").join("")}</tbody></table></div>`:"<p>No records yet.</p>";
function alerts(data){
  return data.incidents.map(i=>card(i.plate+" · "+title(i.state),
    `<p>${esc(i.detail)}</p><p>${esc(new Date(i.reported).toLocaleString("en-KE",{timeZone:"Africa/Nairobi"}))} EAT</p>`+
    (i.state==="open"?button("Acknowledge","acknowledge",i.id,"danger"):
      form("resolve",field("resolution","How was this resolved?","text",'maxlength="300"'),"Resolve",i.id)),"alert")).join("");
}
function stopsMap(stops){
  const points=stops.filter(s=>Number.isFinite(s.lat)&&Number.isFinite(s.lng));
  if(!points.length)return "<p>Add stop coordinates in the Android school workspace to plot your route.</p>";
  const x=points.map(p=>p.lng), y=points.map(p=>p.lat);
  const mid=a=>(Math.min(...a)+Math.max(...a))/2;
  const scale=Math.min(390/(Math.max(...x)-Math.min(...x)||.0001),190/(Math.max(...y)-Math.min(...y)||.0001));
  const dots=points.map((p,i)=>`<g transform="translate(${220+(p.lng-mid(x))*scale} ${120-(p.lat-mid(y))*scale})"><title>${esc(p.name)}</title><circle r="${p.bus?15:11}" fill="${p.bus?"#b64b19":"#006d65"}"/><text text-anchor="middle" y="4" font-size="11" fill="white">${i+1}</text></g>`).join("");
  return `<p>Stop positions · North up</p><svg class="plot" role="img" aria-label="Stop positions" viewBox="0 0 440 240"><defs><pattern id="grid" width="24" height="24" patternUnits="userSpaceOnUse"><path d="M24 0H0V24" fill="none" stroke="#cfdee4"/></pattern></defs><rect width="440" height="240" fill="url(#grid)"/>${dots}</svg>`+
    table(["Pin","Stop","Bus"],points.map((s,i)=>[i+1,s.name,s.busPlate]));
}
function liveCards(d){
  return d.trips.map(t=>{
    const tracking=t.tracking;
    if(!tracking)return "";
    const {fix,stops,diversion,suggestion}=tracking;
    const fresh=tracking.fresh&&fix&&Date.now()-fix.at<=45000;
    const time=fix?new Date(fix.at).toLocaleTimeString("en-KE",{timeZone:"Africa/Nairobi"}):"";
    const points=stops.map(s=>({...s,busPlate:t.plate}));
    if(fix)points.push({...fix,name:fresh?"Bus now":"Last fix",busPlate:t.plate,bus:true});
    const idToName=id=>stops.find(s=>s.id===id)?.name;
    return card(t.plate+" · "+(fresh?"Live":"ETA paused"),
      '<div class="telemetry" data-at="'+(fresh?Number(fix.at):0)+'">'+
      '<p>'+(fix?esc(fix.source)+" · "+esc(time)+" EAT":"Waiting for location")+'</p>'+
      (tracking.deviated?'<p class="bad">Possible route deviation. Check with the crew.</p>':"")+
      (diversion?'<p class="bad">Diversion · '+esc(diversion.status)+" · "+esc(diversion.reason)+'</p>':"")+
      '<div class="split"><div>'+stopsMap(points)+'</div><div class="stack"><div class="estimates">'+
      (fresh?table(["Stop","Arrival"],stops.map(s=>[s.name,s.visited?"Arrived":s.minutes==null?"—":s.minutes+" min"])):"<p>Check the last fix and contact the crew.</p>")+
      (fresh && suggestion.length?'<p>Nearest-stop suggestion · '+esc(suggestion.map(idToName).join(" → "))+"</p>"+
      button("Approve suggested order","approveRoute",t.id)+button("Save as approved alternative","saveAlternative",t.id):"")+"</div>"+
      (tracking.messages.length?'<details><summary>Trip messages</summary>'+table(["From","Message"],tracking.messages.map(m=>[m.role,m.en]))+"</details>":"")+
      '</div></div></div>');
  }).join("");
}
function absences(d){
  if(!d.absences?.length)return "";
  return card("Absence notices",d.absences.map(a=>'<div class="row item"><div><strong>'+esc(a.name)+
    '</strong><p>'+esc(a.from)+" to "+esc(a.until)+" · "+esc(a.period)+(a.weekly?" · weekly":"")+"</p></div>"+
    (a.acknowledged?"Confirmed":button("Acknowledge absence","ackAbsence",a.id))+"</div>").join(""));
}
function overview(d){
  const metrics=[["Active trips",d.trips.length],["On board",d.trips.reduce((a,t)=>a+t.aboard,0)],
    ["Delayed",d.trips.filter(t=>t.delay>0).length],["Open incidents",d.incidents.length]];
  return safetyCards(d)+alerts(d)+liveCards(d)+absences(d)+'<div class="stats">'+metrics.map(([k,v])=>`<article><small>${k}</small><b>${v}</b></article>`).join("")+"</div>"+
    card("Active trips",table(["Bus","Driver","Attendant","On board","Delay (min)"],d.trips.map(t=>[t.plate,t.driverName,t.attendantName,t.aboard,t.delay]))+
      '<p>Counts reflect synced attendance. Delays are entered by staff.</p>')+
    '<div class="split">'+card("Stop map",stopsMap(d.stops))+card("Due within 30 days",reminders(d))+'</div>';
}
function reminders(d){
  return table(["Record","Requirement","Due"],[...d.reminders].sort((a,b)=>Number(b.blocked)-Number(a.blocked)).map(r=>[r.name,title(r.label),r.due]));
}
function readiness(d){
  const bus=select("bus","Bus",d.buses,"plate");
  const docs=[...d.buses.map(b=>[b,"insurance"]),...d.buses.map(b=>[b,"inspection"]),...d.drivers.map(r=>[r,"licence"])];
  return card("Renewals and missing records",reminders(d))+
    card("Documents",'<p>Upload a JPEG up to 512 KB. Confirm each expiry date against the document.</p>'+
      docs.map(([r,label])=>`<details><summary>${esc(r.plate||r.name)} · ${title(label)} · ${esc(r[label]||"Missing")}</summary>`+
        (r[label]?button("View image","download",r.id+"|"+label):"")+
        form("document",field("expiry","Expiry date","date")+field("file","Document","file",'accept="image/jpeg"'),"Save",r.id+"|"+label)+"</details>").join("")+
      (!docs.length?"<p>Register a driver or bus to add documents.</p>":""))+
    card("Service schedule",table(["Bus","Next service","Last note"],d.buses.map(b=>[b.plate,b.maintenance,b.serviceNotes]))+
      form("service",bus+field("due","Next service","date")+field("notes","Service notes"),"Save schedule"))+
    card("Daily safety check",'<p>Tick each item that passed. Any unchecked item blocks dispatch.</p>'+
      form("check",bus+["brakes","tyres","lights","seatbelts","exits"].map(k=>`<label><input type="checkbox" name="${k}">${title(k)}</label>`).join(""),"Record result")+
      table(["Bus","Last check","Result"],d.buses.map(b=>[b.plate,b.checked||"None",b.checked!==d.today?"Due today":Object.values(b.checks||{}).every(Boolean)?"Passed":"Failed"])));
}
function safetyCards(d){
  return d.trips.map(t=>{
    const notices=(t.students||[]).filter(s=>s.waitUntil || (s.check && s.check!=="closed"));
    const outstanding=[...new Set((t.alerts||[]).filter(a=>!a.travel && Date.now()-a.at>=60000 &&
      !["resolved","replacement_confirmed"].includes(a.type)).flatMap(a=>a.phones.filter(p=>!a.ack.includes(p))))];
    if(!t.sos && !notices.length && !outstanding.length)return "";
    const gps=t.sos?.location;
    const breakdown=t.sos?.category==="breakdown" && !t.sos.transferredAt;
    return card(t.plate+" · "+(t.sos?"SOS · "+t.sos.category:"Safety follow-up"),
      (gps?"<p>Reported GPS: "+esc(gps.lat)+", "+esc(gps.lng)+"</p>":"")+
      notices.map(s=>"<p>"+esc(s.name)+" · "+esc(s.check || (s.waitUntil<=Date.now()?"Follow emergency plan":"Awaiting collection"))+
        (s.waitUntil?" · "+esc(s.plan):"")+"</p>").join("")+
      outstanding.map(p=>'<p><a href="tel:+'+esc(p)+'">Call +'+esc(p)+'</a> · response overdue</p>').join("")+
      (breakdown?(t.replacement?"<p>Transfers to "+esc(t.replacement.plate)+" pending. Confirm each child on Android.</p>":
        form("replace",select("bus","Replacement bus",d.buses.filter(b=>b.id!==t.bus),"plate"),"Send replacement",t.id)):
        t.sos?form("resolveSOS",field("detail","Response and resolution"),"Resolve SOS",t.id):""),"alert");
  }).join("");
}
function dispatch(d){
  const registered=d.students.filter(s=>!d.trips.some(t=>t.students?.some(r=>r.id===s.id)));
  const roster=registered.map(s=>`<div class="wide rider"><label><input type="checkbox" name="rider" value="${esc(s.id)}">${esc(s.name)} · ${esc(s.admission)}</label>
    <div hidden><label>Mapped stop<select disabled required><option value="">Choose stop…</option>${d.stops.filter(p=>Number.isFinite(p.lat)&&Number.isFinite(p.lng)).map(p=>`<option value="${esc(p.id)}">${esc(p.order)} · ${esc(p.name)} ${esc(p.busPlate)}</option>`).join("")}</select></label><label>Agreed fallback plan<input disabled maxlength="300" required placeholder="Where and with whom will this child stay?"></label></div></div>`).join("");
  return safetyCards(d)+absences(d)+card("Start a trip","<p>Assign phone roles in My school on Android. Crew, guardians, coordinator and headteacher must sign in by phone before dispatch.</p>"+
    (registered.length?form("dispatch",select("bus","Bus",d.buses,"plate")+select("driver","Driver",d.drivers)+select("attendant","Attendant",d.attendants)+
    '<label>Period<select name="period"><option value="morning">Morning</option><option value="afternoon">Afternoon</option></select></label>'+
    '<label class="wide"><input type="checkbox" name="useTracker">Prefer a registered bus GPS tracker</label>'+
    field("coordinator","Coordinator phone","tel")+field("headteacher","Headteacher phone","tel")+
    '<label class="wide"><input type="checkbox" name="remember">Save the crew as default for this bus</label>'+
    '<div class="wide"><strong>Select riders and confirm their fallback plans</strong></div>'+roster,"Start trip"):
    "<p>Register available students and guardians first.</p>"))+
    d.trips.map(t=>card(t.plate+" · "+t.driverName+" / "+t.attendantName+(t.temporary?" · Replacement crew":""),
      table(["Student","Attendance","Substitute","Safety check"],(t.students||[]).map(s=>[
        s.name,s.state,s.substitute?s.substitute.name+(s.substitute.verified?" (verified)":" (pending)"):"",s.check||""]))+
      (t.students||[]).filter(s=>s.substitute && !s.substitute.verified && ["expected","aboard"].includes(s.state) && !s.check)
        .map(s=>button("Verify "+s.substitute.name+" for "+s.name,"verify",[t.id,s.id,s.version].join("|"))).join("")+
      form("update",field("delay","Minutes late","number",`min="0" max="1440" value="${Number(t.delay)}"`),"Update",t.id)+
      '<div class="item">'+(t.ending && t.aboard===0 && !t.sos && !t.replacement?button("Confirm empty and end trip","finish",t.id):
        "<p>Awaiting the attendant’s end check, individual outcomes and any open safety alerts.</p>")+"</div>")).join("");
}
function registry(d,kind,columns){
  const list=columns[kind], heading=title(kind);
  const legacy=d.drivers.filter(driver=>driver.active&&!driver.phone);
  const migration=kind==="drivers"&&legacy.length?card("Link existing drivers",
    "<p>Verify the number with the driver first. Linking it enables phone sign-in and keeps their existing record.</p>"+
    form("linkDriver",select("id","Driver",legacy.map(driver=>({...driver,name:driver.name+" · "+driver.email})))+
      field("phone","Verified mobile","tel"),"Link driver phone")):"";
  return card("School records",'<div class="row">'+Object.keys(columns).map(k=>button(title(k)+" ("+d[k].length+")","kind",k,k===kind?"":"outline")).join("")+"</div>")+
    migration+card("Add to "+kind,form("manual",list.map(k=>field(k,k==="guardian"?"Guardian phone":title(k),k==="email"?"email":k==="capacity"?"number":"text")).join(""),"Preview record")+
      '<div class="item row"><strong>Import up to 100 rows</strong>'+button("CSV template","csv")+button("Excel template","xlsx")+'</div>'+
      form("file",field("file","Use the "+kind+" template","file",'accept=".xlsx,.csv"'),"Preview file")+
      (kind==="students"?"<p>Register parents first. Use their phone numbers in the guardian column.</p>":"")+
      '<div id="preview" aria-live="polite"></div>')+
    card(heading,table(list.map(title),d[kind].map(r=>list.map(k=>r[k]))));
}
const kes=n=>"KES "+Number(n).toLocaleString("en-KE");
const options=items=>items.map(id=>({id,name:id}));
const amountField=()=>field("amount","Amount in KES","number",'min="1" max="10000000" step="1"');
const referenceField=()=>field("reference","Statement reference","text",'minlength="4" maxlength="48"');
function planPanel(plan){
  if(!plan?.end)return card("Safiri subscription","<p>Pilot access. A priced plan has not been activated.</p>");
  return card("Safiri · "+plan.plan+" · "+plan.status,
    "<p>Term ends "+esc(plan.end)+" · "+plan.grace+" grace days. "+
    (plan.renewal?"Renewal requested for "+plan.renewal+" days.":"")+"</p>"+
    form("requestRenewal",select("days","Renewal in days",options([30,90,120,365])),"Request renewal"),
    plan.days<=7||plan.restricted?"alert":"");
}
function financePage(data,book){
  if(!book)return planPanel(data.plan);
  const {invoices,entries,summary:s}=book;
  const bills=invoices.map(i=>({...i,name:i.name+" · "+i.term+" · "+kes(i.balance)}));
  const payments=entries.filter(e=>e.amount>(e.refunded||0)).map(e=>({...e,name:e.reference+" · "+kes(e.amount-(e.refunded||0))}));
  return '<div class="stats">'+[["Invoiced",s.billed],["Net receipts",s.net],["Balance",s.balance],["Overdue",s.overdue]]
    .map(([label,n])=>'<article><small>'+label+'</small><b>'+esc(kes(n))+'</b></article>').join("")+'</div>'+
    card("Transport fees",'<p>Record confirmed transactions only. Entries here do not transfer money.</p>'+
      form("issueFee",select("student","Student",data.students.map(s=>({id:s.id,name:s.name+" · "+s.admission})))+
      field("term","Term and year")+field("due","Due date","date")+amountField(),"Issue invoice")+
      form("payFee",select("invoice","Open invoice",bills.filter(i=>i.balance))+
      select("channel","Payment method",options(["mpesa","bank"]))+referenceField()+amountField(),"Record payment"))+
    card("Invoices",table(["Student","Term","Due","KES","Paid","Balance","Status","Reminder"],
      invoices.map(i=>[i.name,i.term,i.due,i.total,i.paid,i.balance,i.status,i.reminder||""]))+
      form("remindFee",select("invoice","Unpaid invoice",bills.filter(i=>i.balance)),"Show reminder in parent app"))+
    card("Bank statement check",'<p>Use a CSV with only reference, amount and currency. Match posted bank receipts in KES. The file stays on this device.</p>'+
      form("bankFile",field("file","Statement CSV","file",'accept=".csv"'),"Preview matches")+
      '<div id="bankReview" aria-live="polite"></div>')+
    card("Receipts and refunds",'<p>'+s.unreconciled+' unchecked entries · '+s.discrepancies+' ledger discrepancies</p>'+
      table(["Receipt","Date","Invoice","Channel","Reference","Signed KES","Checked"],entries.map(e=>
        [e.receipt,e.date,e.invoice,e.channel,e.reference,e.amount,e.reconciled?"Yes":"No"]))+
      form("reconcile",select("entry","Receipt",entries.filter(e=>!e.reconciled),"receipt")+referenceField()+
        field("amount","Signed amount in KES","number"),"Match statement")+
      form("refundFee",select("original","Payment to refund",payments)+referenceField()+amountField(),"Record confirmed refund")+
      '<div class="item row">'+button("Accounting CSV","accounting")+button("Print or save PDF","print")+"</div>")+
    planPanel(data.plan);
}
const reportGrid=rows=>rows.length?table(Object.keys(rows[0]).map(title),rows.map(r=>Object.values(r))):"<p>No activity in this period.</p>";
function reportsPage(data,r,dates){
  return card("Report period",form("reports",field("from","From","date",'value="'+dates.from+'"')+
    field("until","Until","date",'value="'+dates.until+'"'),"Apply dates")+
    '<div class="item row">'+button("Excel workbook","workbook")+button("Print or save PDF","print")+"</div>")+
    card("School email summary",'<p>Schedule · '+esc(r.frequency||"off")+'. Only your verified administrator email can receive this summary. Delivery requires the email service.</p>'+
      form("scheduleReport",select("frequency","Frequency",options(["off","weekly","monthly"])),"Save schedule"))+
    card("Monthly trends",'<p>Amounts in KES. Late counts use reported delays. Messages count retained parent messages.</p>'+reportGrid(r.months))+
    card("Drivers",reportGrid(r.drivers.map(tripMetrics)))+
    card("Routes",reportGrid(r.routes.map(tripMetrics)))+card("Trip history",reportGrid(r.history))+
    planPanel(data.plan)+
    (data.plan?.finance===false?"":card("Operating expense",form("addCost",select("bus","Bus",data.buses,"plate")+
      select("kind","Expense",options(["fuel","maintenance"]))+field("date","Date","date")+referenceField()+amountField(),"Record expense")));
}
function tripMetrics({name,trips,boarded,absent,late,unknown,incidents,messages}){
  return {name,trips,boarded,absent,late,unknown,incidents,messages};
}

const percent=value=>value==null?"Pending":Number(value).toLocaleString("en-KE",{maximumFractionDigits:2})+"%";
const ratio=r=>r.numerator+" of "+r.denominator;
const callRate=n=>n==null?"Pending":Number(n).toFixed(2);
function outcomes(s){
  if(!s)return card("Pilot measures","<p>No measurement window configured.</p>");
  const groups=[
    ["Accountability",s.accountability,ratio(s.accountability)+" trips verified · "+s.unresolved+" unresolved"],
    ["Arrival within 5 min",s.accuracy,ratio(s.accuracy)+" stops · "+s.missingPrediction+" missing ETA · "+s.missingArrival+" missing arrival · "+s.missingRoute+" trips without routes"],
    ["Fewer location calls",s.enquiries,callRate(s.enquiries.base)+" baseline · "+callRate(s.enquiries.current)+" current per 100 trips"],
    ["Parent adoption",s.adoption,ratio(s.adoption)+" households · "+s.app+" app · "+s.sms+" SMS"]
  ];
  const ratings=Object.entries(s.feedback||{}).map(([k,r])=>[k,r.responses,(r.total/r.responses).toFixed(1)]);
  return '<p>'+esc(s.from)+" to "+esc(s.until)+' · Nairobi service dates</p><div class="stats">'+groups.map(([title,r,note])=>
    '<article><small>'+esc(title)+'</small><b>'+esc(percent(r.value))+'</b><strong class="'+(r.met===false?"bad":"")+'">'+
    (r.met==null?"Awaiting data":r.met?"On target":"Below target")+" · "+r.target+'%</strong><p>'+esc(note)+'</p></article>').join("")+'</div>'+card("Pilot feedback",table(["Role and topic","Responses","Mean out of 5"],ratings));
}
function pilotPage(p,today){
  const s=p.summary;
  const number=(name,label,min=0)=>field(name,label,"number",'min="'+min+'" max="1000000" step="1"');
  let html=outcomes(s);
  if(!s||s.until<today)html+=card("Set a measurement window",
    "<p>Use the same school's pre-pilot counts. Enrolled guardian numbers define the household count when you save. The window cannot be replaced until it ends.</p>"+
    form("pilotWindow",field("from","First day","date")+field("until","Last day","date")+
      number("baselineTrips","Baseline trips",1)+number("baselineCalls","Baseline location calls"),"Set window"));
  if(s&&s.from<=today)html+=card("Location enquiries",
    "<p>Baseline · "+p.baselineCalls+" calls across "+p.baselineTrips+" trips. Current total · "+(p.calls??"not recorded")+".</p>"+
    form("pilotCalls",number("calls","Total location calls in this window"),"Update total"))+
    card("Record interview feedback","<p>Record one anonymous score per question. 1 means very difficult and 5 means very easy.</p>"+
    form("pilotFeedback",select("role","Participant",options(["Parent","Driver","Attendant","Coordinator","Headteacher","Administrator"]))+
      select("topic","Topic",options(["Access","ETA","Safety","Communication","Fees"]))+
      select("score","Ease of use",options([1,2,3,4,5])),"Save score"))+
    card("Verified SMS use","<p>Record confirmed participation once per household. A sent notification alone does not count.</p>"+
    form("pilotSms",field("phone","Enrolled guardian number","tel")+select("status","Evidence",options(["Confirmed","Remove confirmation"])),"Update participation"));
  return html;
}
function candidateView(record){
  if(!record)return "";
  const html=record.phases.map(p=>{
    const issues=p.checks.filter(c=>c.result!=="pass").length;
    const rows=p.checks.map(c=>[c.name,c.result,c.device||"",c.proof||"",c.defect||"",c.at?new Date(c.at).toLocaleString("en-KE",{timeZone:"Africa/Nairobi"}):""]);
    return '<details><summary>Phase '+p.phase+" · "+(p.signed?"Signed":issues?issues+" outstanding":"Awaiting sign-off")+'</summary>'+
      table(["Check","Outcome","Device or system","Evidence","Defect","Time EAT"],rows)+
      form("evidence",select("gate","Check",options(p.checks.map(c=>c.name)))+
        select("result","Outcome",options(["blocked","fail","pass"]))+
        field("device","Device model and OS or environment","text",'maxlength="120"')+
        field("proof","Test record or evidence reference","text",'maxlength="300"')+
        '<label>Open defect<input name="defect" maxlength="200"></label>',"Record evidence",p.phase)+
      (p.signed?'<p>Signed by '+esc(p.signed.actor)+" · "+esc(new Date(p.signed.at).toISOString())+'</p>':
        p.ready?button("Sign off phase "+p.phase,"signPhase",p.phase):"")+'</details>';
  }).join("");
  return card(record.id+" · "+(record.complete?"All phases signed":"Release blocked"),
    "<p>Changing a check clears sign-off for that phase and later phases. Use anonymous evidence references.</p>"+html);
}
function pilotControls(data,candidate,selection){
  const approved=data.schools.filter(s=>s.status==="approved");
  return card("Release evidence",form("candidate",field("build","Build ID or commit","text",'pattern="[a-zA-Z0-9_\\-]{7,128}"'),"Open candidate"))+
    candidateView(candidate)+card("Supervised pilot",form("pilotSummary",select("target","School to measure",approved),"View measures"))+
    (selection?'<h2>'+esc(selection.name)+'</h2>'+outcomes(selection.summary):"");
}

function platformView(data){
  const rows=data.schools;
  const review=data.review;
  let html=card("Platform health",'<p>'+data.checked+' notifications checked in the last 24 hours, up to 501. '+data.failures+' with unavailable channels or recipients.</p><p>Recorded Safiri income · '+kes(rows.reduce((a,s)=>a+s.revenue,0))+'</p>');
  html+=card("Monthly cost estimate",'<p>Enter the monthly cost for one school in KES. This calculation stays in your browser.</p>'+
    form("estimate",select("school","School",rows)+["SMS","Maps","Hosting","Maintenance","Support"].map(label=>
      field(label,label,"number",'min="0" step="0.01" max="10000000"')).join(""),"Calculate cost")+
    '<p id="estimate" aria-live="polite"></p>');
  if(review?.schoolId){
    html+=card("Verify "+review.name,"<p>"+[review.administrator,review.location,review.phone,review.email].map(esc).join(" · ")+"</p>"+
      '<details><summary>Registration certificate</summary><img alt="School certificate" style="max-width:100%" src="data:image/jpeg;base64,'+esc(review.certificate)+'"></details>'+
      button("Approve school","approved")+button("Reject submission","rejected","","danger"));
  }
  html+=card("School activity",table(["School","Status","Students","Buses","Trips","Plan","Expiry","Renewal days","Revenue KES"],
    rows.map(s=>[s.name,s.status,s.students,s.buses,s.trips,s.subscription.status,s.subscription.end||"",s.subscription.renewal||"",s.revenue])));
  for(const s of rows.filter(s=>s.status==="approved")){
    const plan=s.subscription;
    const choices=["pilot","small","standard","large"].map(k=>'<option '+(plan.plan===k?"selected":"")+'>'+k+'</option>').join("");
    html+=card(s.name,'<p>First activation starts a 30-day trial. Suspension blocks new dispatches. Active trip safety remains available.</p>'+
      form("configurePlan",'<label>Plan<select name="plan">'+choices+'</select></label>'+
        field("grace","Grace days","number",'min="0" max="90" value="'+(plan.grace??14)+'"')+
        '<label>Support note<input name="support" maxlength="180" value="'+esc(s.support)+'"></label>'+
        '<label><input type="checkbox" name="finance" '+(plan.finance?"checked":"")+'> Finance</label>'+
        '<label><input type="checkbox" name="suspended" '+(plan.status==="suspended"?"checked":"")+'> Suspend</label>',"Save school settings",s.id)+
      (plan.end?form("renewPlan",referenceField()+amountField()+select("days","Paid days",options([30,90,120,365]))+
        field("discount","Discount % on first term only","number",'min="0" max="99"'),"Record paid renewal",s.id):""));
  }
  return html+card("Recent audit activity",table(["Time","School ID","Action"],data.audit.map(r=>[new Date(r.at).toLocaleString("en-KE",{timeZone:"Africa/Nairobi"}),r.school,r.action])));
}

export function mount(api,{columns,template,parseFile,matchBank,exportReport,platform=false}){
  let book,report,dates,pilot,candidate,selection,bankMatches=[];
  async function extras(){
    dates??={from:data.today.slice(0,7)+"-01",until:data.today};
    if(page==="Finance")book=data.plan?.finance===false?null:await api({action:"finance"});
    if(page==="Pilot")pilot=await api({action:"pilot"});
    if(page==="Reports")report=await api({action:"reports",...dates});
  }
  let active=true, page="Overview",kind="buses",data,pending=null,busy=false,dirty=false;
  const view=el("view"),nav=document.querySelector("nav");
  function notice(text,bad=false){
    el("status").textContent=text;
    el("status").className=bad?"bad":"good";
  }
  function draw(){
    bankMatches=[];
    dirty=false;
    pending=null;
    if(platform){
      el("title").textContent="Platform oversight";
      el("school").textContent="Safiri";
      el("day").textContent="Nairobi · EAT";
      view.innerHTML=pilotControls(data,candidate,selection)+platformView(data);
      return;
    }
    el("title").textContent=page;
    nav.innerHTML=Object.keys(paths).map(name=>`<button data-page="${name}" ${name===page?'aria-current="page"':""}><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" aria-hidden="true"><path d="${paths[name]}"/></svg>${name}</button>`).join("");
    el("school").textContent=data.name;
    el("day").textContent=data.today+" · Nairobi";
    view.innerHTML=page==="Pilot"?pilotPage(pilot,data.today):page==="Finance"?financePage(data,book):page==="Reports"?reportsPage(data,report,dates):
      page==="Overview"?(data.plan?.days<=7||data.plan?.restricted?planPanel(data.plan):"")+overview(data):page==="Readiness"?readiness(data):
      page==="Registry"?registry(data,kind,columns):page==="Dispatch"?dispatch(data):
      safetyCards(data)+alerts(data)+card("Report a fleet incident",'<p>Open incidents block new trips on this bus. Contact the school directly for emergencies.</p>'+
      form("report",select("bus","Bus",data.buses,"plate")+field("detail","What happened?","text",'maxlength="300"'),"Report incident"));
  }
  async function run(fn){
    if(busy||!active)return;
    busy=true;
    el("refresh").disabled=true;
    nav.inert=true;
    view.inert=true;
    try{await fn();}
    catch(e){if(active){notice(e.message,true);el("status").scrollIntoView({block:"nearest"});}}
    finally{
      busy=false;
      if(active){el("refresh").disabled=false;view.inert=false;nav.inert=false;}
    }
  }
  async function load(text=""){
    const next=await api({action:platform?"platform":"dashboard"});
    if(!active)return;
    data=next;
    if(!platform)await extras();
    else{
      if(candidate)candidate=await api({action:"candidate",build:candidate.id});
      if(selection)selection={...selection,...await api({action:"pilotSummary",target:selection.target})};
    }
    if(!active)return;
    draw();
    notice(text+"Updated "+new Date().toLocaleTimeString("en-KE",{timeZone:"Africa/Nairobi"})+" EAT");
  }
  async function commit(payload){
    await api(payload);
    if(!active)return;
    pending=null;
    view.replaceChildren();
    notice("Saved. Refreshing…");
    await load("Saved. ");
  }
  async function preview(rows){
    const result=await api({action:"preview",kind,rows});
    if(!active)return;
    const ok=result.rows.every(r=>!r.errors.length);
    pending=ok?rows:null;
    const list=columns[kind];
    el("preview").innerHTML='<div class="item"><strong>Review '+kind+'</strong></div>'+
      table(["Row",...list.map(title),"Check"],result.rows.map(r=>[r.line,...list.map(k=>r.record[k]),r.errors.join(". ")||"Ready"]))+
      (ok?(['parents','drivers','attendants'].includes(kind)?'<p>Saving will enable school phone sign-in for these numbers. Check each number first.</p>':"")+
      button("Save "+rows.length+" record(s)","save","",""):'<p class="bad">Correct the errors and preview again. No rows were saved.</p>');
  }
  nav.onclick=e=>{
    const target=e.target.closest("[data-page]");
    if(!target||!data||busy)return;
    run(async()=>{
      const old=page;
      page=target.dataset.page;
      try{await extras();if(active)draw();}
      catch(e){page=old;throw e;}
    });
  };
  view.onchange=e=>{
    const f=e.target.form;
    if(f?.dataset.op==="bankFile"){bankMatches=[];el("bankReview").replaceChildren();}
    if(e.target.name==="rider"){
      const label=e.target.closest(".rider").lastElementChild;
      label.hidden=!e.target.checked;
      label.querySelectorAll("input,select").forEach(c=>c.disabled=!e.target.checked);
    }
    if(f?.dataset.op==="dispatch" && e.target.name==="bus"){
      const bus=data.buses.find(b=>b.id===e.target.value);
      f.elements.driver.value=bus?.defaultDriver||"";
      f.elements.attendant.value=bus?.defaultAttendant||"";
      f.elements.remember.checked=false;
    }
  };
  view.oninput=e=>{
    if(e.target.form?.dataset.op==="update"){
      const end=e.target.closest("article").querySelector('[data-action="finish"]');
      if(end)end.disabled=true;
    }
    dirty=true;
    if(el("preview")){pending=null;el("preview").replaceChildren();}
  };
  view.onsubmit=e=>{
    e.preventDefault();
    const f=e.target,action=f.dataset.op, input=Object.fromEntries(new FormData(f));
    run(async()=>{
      if(action==="pilotSummary"){
        const school=data.schools.find(s=>s.id===input.target);
        selection={target:school.id,name:school.name,...await api({action,target:school.id})};
        if(active)draw();
        return;
      }
      if(action==="candidate"||action==="evidence"){
        if(action==="evidence")Object.assign(input,{phase:Number(f.dataset.id),build:candidate.id,revision:candidate.revision});
        candidate=await api({action,...input});
        if(active){draw();notice(action==="candidate"?"Candidate loaded.":"Evidence saved.");}
        return;
      }
      if(["pilotCalls","pilotSms","pilotFeedback","pilotWindow"].includes(action)){
        for(const k of ["calls","baselineTrips","baselineCalls","score"])if(k in input)input[k]=Number(input[k]);
        if(action==="pilotSms")input.confirmed=input.status==="Confirmed";
        if(action==="pilotWindow"){
          if(!confirm("Freeze the dates, baseline and eligible household count?"))return;
        }else input.from=pilot.summary.from;
        return commit({action,...input});
      }
      if(action==="bankFile"){
        const rows=await matchBank(input.file,book.entries);
        if(!active)return;
        bankMatches=rows.filter(row=>row.entry);
        el("bankReview").innerHTML=table(["Reference","Signed KES","Result"],rows.map(r=>[r.reference,r.amount,r.status]))+
          (bankMatches.length?button("Reconcile "+bankMatches.length+" matches","confirmBank"):"");
        return;
      }
      if(action==="estimate"){
        const row=data.schools.find(s=>s.id===input.school);
        const total=["SMS","Maps","Hosting","Maintenance","Support"].reduce((n,k)=>n+Math.round(Number(input[k])*100),0)/100;
        el("estimate").textContent=[kes(total)+" monthly",row.students?kes(total/row.students)+" per student":"",
          row.buses?kes(total/row.buses)+" per bus":""].filter(Boolean).join(" · ");
        return;
      }
      if(action==="configurePlan"||action==="renewPlan"){
        input.target=f.dataset.id;
        if(action==="configurePlan"){
          input.finance=f.elements.finance.checked;input.suspended=f.elements.suspended.checked;
          input.grace=Number(input.grace);
        }else for(const key of ["days","discount","amount"])input[key]=Number(input[key]);
        if(!confirm("Confirm changes for "+data.schools.find(s=>s.id===input.target).name+"?"))return;
        return commit({action,...input});
      }
      if(action==="reports"){
        const next=await api({action,...input});
        if(active){dates=input;report=next;draw();}
        return;
      }
      if(["payFee","refundFee","reconcile","issueFee","addCost"].includes(action)){
        input.amount=Number(input.amount);
        if(action==="refundFee"){
          const payment=book.entries.find(e=>e.id===input.original);
          input.invoice=payment.invoice;input.channel=payment.channel;
        }
        if(!confirm("Confirm this record for "+kes(input.amount)+"?"))return;
      }
      if(action==="requestRenewal")input.days=Number(input.days);
      if(action==="manual"||action==="file"){
        pending=null;
        el("preview").replaceChildren();
        return preview(action==="manual"?[input]:await parseFile(input.file,kind));
      }
      if(action==="dispatch"){
        input.useTracker=f.elements.useTracker.checked;
        input.remember=f.elements.remember.checked;
        input.passengers=[...f.querySelectorAll("input[name=rider]:checked")].map(c=>({
          id:c.value,stop:c.closest(".rider").querySelector("select").value,plan:c.closest(".rider").querySelector("input[required]").value
        }));
        delete input.rider;
        if(!input.passengers.length)throw Error("Select at least one rider.");
      }
      if(action==="document"){
        if(input.file.size>524288||input.file.type!=="image/jpeg")throw Error("Use a JPEG up to 512 KB.");
        input.file=await new Promise((resolve,reject)=>{
          const reader=new FileReader();
          reader.onload=()=>resolve(reader.result);
          reader.onerror=()=>reject(Error("Cannot read file."));
          reader.readAsDataURL(input.file);
        });
        [input.id,input.label]=f.dataset.id.split("|");
      }else if(action==="check"){
        input.checks=Object.fromEntries([...f.querySelectorAll("input")].map(c=>[c.name,c.checked]));
      }else if(["resolve","update","replace","resolveSOS"].includes(action)){
        input.id=f.dataset.id;
        if(action==="update"){input.delay=Number(input.delay);}
      }
      return commit({action,...input});
    });
  };
  view.onclick=e=>{
    const target=e.target.closest("[data-action]");
    if(!target)return;
    const {action,id}=target.dataset;
    run(async()=>{
      if(action==="signPhase"){
        if(confirm("Sign phase "+id+" for "+candidate.id+" using the reviewed evidence?")){
          candidate=await api({action,phase:Number(id),build:candidate.id,revision:candidate.revision});
          if(active){draw();notice("Sign-off recorded.");}
        }
        return;
      }
      if(platform&&["approved","rejected"].includes(action)){
        if(confirm("Mark "+data.review.name+" as "+action+"?"))
          await commit({action:"decide",decision:action,version:data.review.version,schoolId:data.review.schoolId});
        return;
      }
      if(action==="confirmBank"){
        if(!bankMatches.length||!confirm("Confirm the matched receipts against this statement?"))return;
        let count=0;
        for(const {reference,entry,amount} of bankMatches){
          if(!active)return;
          try{await api({action:"reconcile",entry,amount,reference});count++;}
          catch{throw Error(count+" matched before processing stopped. Refresh and check remaining items.");}
        }
        await load(count+" bank receipts matched. ");
        return;
      }
      if(action==="print"){window.print();return;}
      if(["accounting","workbook"].includes(action)){
        const file=await exportReport(action,action==="accounting"?book:report);
        if(!active)return;
        const link=document.createElement("a");
        link.href=URL.createObjectURL(file);
        link.download=action==="accounting"?"transport-ledger.csv":"school-report.xlsx";
        link.click();setTimeout(()=>URL.revokeObjectURL(link.href),3000);
        return;
      }
      if(action==="approveRoute"||action==="saveAlternative"){
        const order=data.trips.find(t=>t.id===id).tracking.suggestion;
        if(confirm("Approve this stop order after checking road access and safety?"))await commit({action,id,order});
        return;
      }
      if(action==="ackAbsence"){await commit({action,id});return;}
      if(action==="verify"){
        const [trip,student,v]=id.split("|");
        if(confirm("Have you independently verified the substitute and guardian authorisation?"))
          await commit({action,id:trip,student,version:Number(v)});
        return;
      }
      if(action==="kind"){kind=id;draw();return;}
      if(action==="csv"||action==="xlsx"){
        const a=document.createElement("a");
        a.download=kind+"."+action;
        a.href=URL.createObjectURL(await template(kind,action));
        a.click();setTimeout(()=>URL.revokeObjectURL(a.href),3000);
      }else if(action==="save"&&pending){
        await commit({action:"import",kind,rows:pending});
      }else if(action==="download"){
        const [record,label]=id.split("|");
        const {file}=await api({action,id:record,label});
        if(!active)return;
        const img=document.createElement("img");
        img.alt=label;img.style.width="100%";img.src=file;target.replaceWith(img);
      }else if(action==="acknowledge"||action==="finish"){
        if(action==="finish"&&!confirm("Have staff checked the bus and confirmed nobody remains aboard?"))return;
        await commit({action,id});
      }
    });
  };
  el("refresh").onclick=()=>run(()=>load());
  notice("Loading verified school…");
  run(()=>load());
  const timer=setInterval(()=>{
    if(!platform&&!document.hidden&&!dirty&&page==="Overview")run(()=>load());
  },15000);
  const age=setInterval(()=>{
    view.querySelectorAll(".telemetry[data-at]").forEach(node=>{
      if(Number(node.dataset.at)>0&&Date.now()-Number(node.dataset.at)>45000){
        node.dataset.at="0";
        node.closest("article").querySelector("h2").textContent="Last known position · ETA paused";
        node.querySelector(".estimates").textContent="GPS update overdue. Contact the crew.";
      }
    });
  },1000);
  return ()=>{
    active=false;
    clearInterval(timer);clearInterval(age);
    nav.replaceChildren();view.replaceChildren();
    view.onsubmit=view.onclick=view.oninput=view.onchange=nav.onclick=el("refresh").onclick=null;
    el("school").textContent="";
    notice("");
    data=pending=null;
  };
}
