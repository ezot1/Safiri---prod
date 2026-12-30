const {SafetyError}=require("./trip-policy");
const {clean}=require("./fleet-policy");
const FRESH=45000, ARRIVAL=90;
const active=s=>s.state==="expected"||s.state==="aboard";
const valid=p=>Number.isFinite(p?.lat)&&Math.abs(p.lat)<=90&&Number.isFinite(p?.lng)&&Math.abs(p.lng)<=180;
const need=(ok,msg)=>{if(!ok)throw new SafetyError(msg);};
function distance(a,b){
  const rad=Math.PI/180;
  const h=Math.sin((a.lat-b.lat)*rad/2)**2+Math.cos(a.lat*rad)*Math.cos(b.lat*rad)*Math.sin((a.lng-b.lng)*rad/2)**2;
  return 12742000*Math.asin(Math.sqrt(Math.min(1,h)));
}
function snapshotRoute(students,rows,stops,plate){
  const ids=new Set();
  for(const s of students){
    const stopId=rows.find(r=>r.id===s.id)?.stop;
    const stop=stops.find(p=>p.id===stopId);
    need(valid(stop) && (!stop.busPlate || stop.busPlate===plate),"Choose a mapped stop on this bus for every rider.");
    s.stop=stopId;
    ids.add(stopId);
  }
  return stops.filter(p=>ids.has(p.id)).sort((a,b)=>a.order-b.order||a.id.localeCompare(b.id))
    .map(({id,name,lat,lng})=>({id,name,lat,lng}));
}
function source(t,now){
  const fixes=t.fixes||{};
  const order=t.useTracker?["tracker","driver","attendant"]:["driver","tracker","attendant"];
  const list=order.map(k=>fixes[k]).filter(p=>p && p.bus===t.bus);
  return list.find(p=>now-p.at<=FRESH)||list.sort((a,b)=>b.at-a.at)[0]||null;
}
function remaining(t){
  const ids=new Set(t.students.filter(active).map(s=>s.stop));
  return (t.route||[]).filter(p=>ids.has(p.id)&&!p.arrived);
}
// Route geometry and a moving average, not a traffic-aware road routing service.
function estimates(t,fix){
  let prior=fix,seconds=0;
  const results=new Map();
  for(const p of remaining(t)){
    seconds+=distance(prior,p)/Math.max(2,t.pace||6.5);
    results.set(p.id,Math.max(1,Math.ceil(seconds/60)));
    prior=p;
    seconds+=45;
  }
  for(const stop of t.route||[])if(stop.arrived)results.set(stop.id,0);
  return results;
}
function deviation(a,b,p){
  if(!valid(a)||!valid(b))return false;
  const scale=Math.cos(p.lat*Math.PI/180);
  const x=(b.lng-a.lng)*scale,y=b.lat-a.lat;
  const r=Math.min(1,Math.max(0,((p.lng-a.lng)*scale*x+(p.lat-a.lat)*y)/(x*x+y*y||1)));
  return distance(p,{lat:a.lat+r*y,lng:a.lng+r*(b.lng-a.lng)})>750;
}
function nearest(start,stops){
  const left=stops.slice(),order=[];
  let p=start;
  while(left.length){
    left.sort((a,b)=>distance(p,a)-distance(p,b));
    p=left.shift();order.push(p.id);
  }
  return order;
}
function live(t,role,phone,now){
  const parent=role==="parent";
  const riders=t.students.filter(s=>active(s)&&(!parent||s.guardian===phone));
  if(parent&&!riders.length)return null;
  const fix=source(t,now),fresh=!!fix&&now-fix.at<=FRESH;
  const eta=fresh?estimates(t,fix):new Map();
  const permitted=new Set(riders.map(s=>s.stop));
  const stops=(t.route||[]).filter(p=>permitted.has(p.id)).map(p=>({
    id:p.id,name:p.name,lat:p.lat,lng:p.lng,minutes:eta.get(p.id)??null,visited:!!p.arrived
  }));
  const driver=t.fixes?.driver;
  const canMessage=role!=="driver"||!!(fresh && driver?.bus===t.bus && now-driver.at<=FRESH &&
    Number.isFinite(driver.speed) && driver.speed<0.5 && Number.isFinite(fix.speed) && fix.speed<0.5);
  const alternative=(t.alternative||[]).filter(id=>remaining(t).some(p=>p.id===id));
  return {
    fix:fix?{lat:fix.lat,lng:fix.lng,at:fix.at,source:fix.source}:null,fresh,stops,
    canMessage,alternative:parent?[]:alternative,
    thresholds:parent?t.preferences?.[phone]||[10,5,0]:[],
    deviated:!!(fresh&&t.offRoute),
    diversion:t.diversion?{status:t.diversion.status,reason:parent?"":t.diversion.reason}:null,
    suggestion:!parent&&fresh?nearest(fix,remaining(t)):[],
    messages:(canMessage?t.chat||[]:[]).filter(m=>!parent||m.guardian===phone)
      .filter(m=>role!=="driver" || m.student==="crew").map(({guardian,...m})=>m)
  };
}
function record(t,input,who,now){
  need(["driver","attendant","tracker"].includes(who),"Not an assigned tracking device.");
  need(input.bus===t.bus && valid(input) && Number.isFinite(input.accuracy) &&
    input.accuracy>=0 && input.accuracy<=100 && Number.isSafeInteger(input.at) &&
    input.at<=now+5000 && now-input.at<=30000,"Waiting for a recent, accurate GPS fix.");
  t.fixes ||= {};
  const old=t.fixes[who],at=Math.min(now,input.at);
  if(old?.bus===t.bus && at<=old.at+3000)return [];
  const speed=Number.isFinite(input.speed)&&input.speed>=0&&input.speed<=60?input.speed:null;
  const fix={source:who,bus:t.bus,lat:input.lat,lng:input.lng,at,speed,accuracy:input.accuracy};
  t.fixes[who]=fix;
  if(source(t,now)!==fix)return [];
  if(speed!==null && speed>1)t.pace=Math.min(22,Math.max(2,(t.pace||6.5)*0.7+speed*0.3));
  const events=[];
  const next=remaining(t)[0];
  if(!t.anchor)t.anchor={lat:fix.lat,lng:fix.lng};
  const off=!!next && deviation(t.anchor,next,fix);
  if(off && !t.offRoute && (!t.lastDeviation || now-t.lastDeviation>=300000)){
    events.push({type:"route_deviation",phones:[t.coordinator],student:null,at:now});
    t.lastDeviation=now;
  }
  t.offRoute=off;
  if(next && distance(fix,next)<=ARRIVAL && input.accuracy<=60){
    next.arrived=at;
    t.anchor={lat:next.lat,lng:next.lng};
  }
  const eta=estimates(t,fix);
  // Freeze the first estimate before arrival. A later fix must never rewrite the forecast.
  if(t.measuring)for(const stop of remaining(t)){
    if(stop.firstEta==null&&distance(stop,fix)>ARRIVAL&&eta.has(stop.id)){
      stop.predictedAt=now;
      stop.firstEta=now+eta.get(stop.id)*60000;
    }
  }
  const sent=new Set();
  for(const s of t.students.filter(active)){
    const minutes=eta.get(s.stop);
    if(minutes===undefined)continue;
    const levels=t.preferences?.[s.guardian]||[10,5,0];
    const level=levels.filter(m=>m>=minutes).sort((a,b)=>a-b)[0];
    if(level===undefined || (s.lastLevel!=null&&level>=s.lastLevel))continue;
    s.lastLevel=level;
    if(minutes===0&&level!==0)continue;
    const key=[s.guardian,s.stop,level].join("/");
    if(sent.has(key))continue;
    sent.add(key);
    events.push({type:minutes===0?"arrived":"approaching",minutes,fixAt:fix.at,bus:t.bus,student:s.id,phones:[s.guardian],at:now});
  }
  return events;
}
const phrases={
  ready:["We are at the stop.","Tumefika kituoni."],
  waiting:["Please wait at the stop.","Tafadhali subiri kituoni."],
  late:["We are running late.","Tumechelewa."],
  call:["Please call the school.","Tafadhali piga simu shuleni."],
  received:["Message received.","Ujumbe umepokelewa."]
};
function interact(t,input,{phone,role},now){
  const events=[];
  if(input.action==="preferences"){
    const list=input.levels;
    need(role==="parent" && Array.isArray(list)&&list.length<=5 &&
      list.every(n=>Number.isInteger(n)&&n>=0&&n<=60),"Choose up to five alerts from 0 to 60 minutes.");
    t.preferences||={};
    t.preferences[phone]=[...new Set(list)].sort((a,b)=>b-a);
  }else if(input.action==="message"){
    const panel=live(t,role,phone,now);
    need(panel?.canMessage,"Messaging requires a stopped vehicle and a fresh speed reading for drivers.");
    if(role==="driver"){
      need(Object.hasOwn(phrases,input.phrase),"Drivers can send quick messages only.");
      const [en,sw]=phrases[input.phrase];
      t.chat=[...(t.chat||[]),{role,at:now,student:"crew",guardian:null,en,sw}].slice(-100);
      return events;
    }
    const s=t.students.find(r=>r.id===input.student&&active(r));
    need(s && (role!=="parent"||s.guardian===phone),"Choose an active rider.");
    need(role!=="driver" && (Object.hasOwn(phrases,input.phrase)||clean(input.text,240)),
      "Choose a message or enter text.");
    const [en,sw]=Object.hasOwn(phrases,input.phrase)?phrases[input.phrase]:[input.text.trim(),input.text.trim()];
    t.chat=[...(t.chat||[]),{role,at:now,student:s.id,guardian:s.guardian,en,sw}].slice(-100);
  }else if(input.action==="divert"){
    need(["attendant","driver"].includes(role)&&clean(input.reason,180),"Enter a diversion reason.");
    need(role!=="driver"||live(t,role,phone,now).canMessage,"Stop before reporting a diversion.");
    t.diversion={reason:input.reason.trim(),at:now,status:input.urgent===true?"immediate review":"requested"};
    events.push({type:"diversion_review",at:now,student:null,phones:[t.coordinator,t.headteacher]});
  }else if(["approveRoute","saveAlternative","useAlternative"].includes(input.action)){
    const use=input.action==="useAlternative";
    if(use){
      need(["attendant","driver"].includes(role) && live(t,role,phone,now).canMessage,"Stop before switching routes.");
    }else need(["owner","coordinator"].includes(role),"Coordinator approval required.");
    const ids=use?live(t,role,phone,now).alternative:input.order;
    if(use)need(Array.isArray(input.order)&&JSON.stringify(input.order)===JSON.stringify(ids),"Refresh the approved alternative.");
    const left=remaining(t);
    need(left.length && Array.isArray(ids)&&ids.length===left.length&&new Set(ids).size===left.length&&
      left.every(p=>ids.includes(p.id)),"Refresh the remaining stops.");
    if(input.action==="saveAlternative"){
      t.alternative=ids.slice();
      return events;
    }
    t.alternative=[];
    t.route=[...t.route.filter(p=>!ids.includes(p.id)),...ids.map(id=>left.find(p=>p.id===id))];
    t.diversion={reason:t.diversion?.reason||"Route adjustment",status:use?"approved alternative in use":"approved",at:now};
    const fix=source(t,now);
    t.anchor=fix?{lat:fix.lat,lng:fix.lng}:null;
    t.offRoute=false;
    if(use)events.push({type:"diversion_review",at:now,student:null,phones:[t.coordinator,t.headteacher]});
    events.push({type:"route_approved",at:now,student:null,phones:[t.driverPhone,t.attendantPhone]});
  }else throw new SafetyError("Unknown trip action.");
  return events;
}
module.exports={record,source,live,remaining,interact,snapshotRoute,phrases,distance,active,FRESH};
