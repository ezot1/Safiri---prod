const el=id=>document.getElementById(id);
const esc=value=>String(value??"").replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
const title=s=>s[0].toUpperCase()+s.slice(1);
const paths={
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
export function mount(api,{columns,template,parseFile}){
  let active=true, page="Overview",kind="buses",data,pending=null,busy=false,dirty=false;
  const view=el("view"),nav=document.querySelector("nav");
  function notice(text,bad=false){
    el("status").textContent=text;
    el("status").className=bad?"bad":"good";
  }
  function draw(){
    dirty=false;
    pending=null;
    el("title").textContent=page;
    nav.innerHTML=Object.keys(paths).map(name=>`<button data-page="${name}" ${name===page?'aria-current="page"':""}><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" aria-hidden="true"><path d="${paths[name]}"/></svg>${name}</button>`).join("");
    el("school").textContent=data.name;
    el("day").textContent=data.today+" · Nairobi";
    view.innerHTML=page==="Overview"?overview(data):page==="Readiness"?readiness(data):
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
    const next=await api({action:"dashboard"});
    if(!active)return;
    data=next;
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
    page=target.dataset.page;
    draw();
  };
  view.onchange=e=>{
    const f=e.target.form;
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
    if(!document.hidden&&!dirty&&page==="Overview")run(()=>load());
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
