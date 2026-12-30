const {day,dateOK}=require("./fleet-policy");
const {canFinish}=require("./trip-policy");
const {key}=require("./finance");
const count=n=>Number.isSafeInteger(n)&&n>=0&&n<=1000000;
const household=(schoolId,phone)=>key("pilot",schoolId,phone);
function verified(s){
  if(s.state==="confirmed")return s.check==="closed"&&!!s.confirmedBy&&!!s.checkedBy&&!!s.closedBy&&s.confirmedBy!==s.closedBy;
  if(s.state==="released")return !!s.collectedBy;
  return s.state==="absent"&&s.version>0;
}
function rate(n,d,target){
  const value=d>0?n*100/d:null;
  return {numerator:n,denominator:d,value,target,met:value===null?null:value>=target};
}
function measure(rows,config,today){
  const {from,until,baselineTrips,baselineCalls,calls}=config;
  const eligible=new Set(config.eligible);
  const app=new Set((config.app||[]).filter(id=>eligible.has(id))),sms=new Set((config.sms||[]).filter(id=>eligible.has(id)));
  let ended=0,safe=0,scheduled=0,hits=0,missingPrediction=0,missingArrival=0,missingRoute=0;
  for(const t of rows){
    if(!dateOK(t.date)||t.date<from||t.date>until||t.date>today)continue;
    // An unfinished journey from a previous service day cannot disappear from the denominator.
    if(t.state!=="finished"&&!t.ending&&t.date===today)continue;
    ended++;
    if(t.students?.length&&canFinish(t)&&t.students.every(verified))safe++;
    if(!t.route?.length)missingRoute++;
    for(const stop of t.route||[]){
      scheduled++;
      const predicted=Number.isFinite(stop.firstEta)&&Number.isFinite(stop.predictedAt)&&stop.predictedAt<stop.firstEta;
      const arrived=Number.isFinite(stop.arrived)&&stop.arrived>0;
      if(!predicted)missingPrediction++;
      if(!arrived)missingArrival++;
      if(predicted&&arrived&&stop.predictedAt<stop.arrived&&Math.abs(stop.firstEta-stop.arrived)<=300000)hits++;
    }
  }
  const base=baselineTrips>0?baselineCalls*100/baselineTrips:null;
  const current=ended&&count(calls)?calls*100/ended:null;
  const reduction=base>0&&current!==null?100*(base-current)/base:null;
  const accuracy=rate(hits,scheduled,90);
  if(missingRoute)accuracy.met=false;
  return {from,until,feedback:config.feedback||{},accountability:rate(safe,ended,100),unresolved:ended-safe,
    accuracy,missingPrediction,missingArrival,missingRoute,
    enquiries:{base,current,value:reduction,target:50,met:reduction===null?null:reduction>=50},
    adoption:rate(new Set([...app,...sms]).size,eligible.size,95),app:app.size,sms:sms.size};
}
async function dashboard(tx,school,config,check,today){
  if(!config)return null;
  const query=school.collection("trips").where("date",">=",config.from).where("date","<=",config.until);
  const trips=await tx.get(query.limit(2001));
  check(trips.size<=2000,"Use a shorter measurement window.");
  const markers=await tx.get(school.collection("pilot_participation").where("window","==",config.from));
  return measure(trips.docs.map(d=>d.data()),{...config,app:markers.docs.map(d=>d.get("household"))},today);
}
async function pilot({tx,school,input,read,check,audit,today,uid}){
  const ref=school.collection("operations").doc("pilot");
  const cfg=(await tx.get(ref)).data();
  if(input.action==="pilot"){
    if(!cfg)return {};
    return {summary:await dashboard(tx,school,cfg,check,today),calls:cfg.calls,
      baselineTrips:cfg.baselineTrips,baselineCalls:cfg.baselineCalls};
  }
  if(input.action==="pilotWindow"){
    const {from,until,baselineTrips,baselineCalls}=input;
    check(dateOK(from)&&dateOK(until)&&from>=today&&from<=until&&Date.parse(until)-Date.parse(from)<=90*86400000&&
      count(baselineTrips)&&baselineTrips>0&&count(baselineCalls),"Check the dates and baseline totals.");
    check(!cfg||cfg.until<today&&from>cfg.until,"Preserve the current measurement window.");
    const eligible=[...new Set((await read("students")).filter(s=>s.guardian).map(s=>household(uid,s.guardian)))];
    check(eligible.length>0,"Enrol students before setting the pilot window.");
    if(cfg)tx.create(school.collection("pilot_history").doc(cfg.from),{...cfg,summary:await dashboard(tx,school,cfg,check,today)});
    tx.set(ref,{from,until,baselineTrips,baselineCalls,calls:null,eligible,sms:[]});
  }else{
    check(cfg&&input.from===cfg.from&&today>=cfg.from,"Refresh the measurement window.");
    if(input.action==="pilotFeedback"){
      const {role,topic,score}=input;
      check(["Parent","Driver","Attendant","Coordinator","Headteacher","Administrator"].includes(role)&&
        ["Access","ETA","Safety","Communication","Fees"].includes(topic)&&Number.isInteger(score)&&score>=1&&score<=5,
        "Choose a role, topic and a score from 1 to 5.");
      const id=role+" / "+topic;
      const feedback=cfg.feedback||{};
      const old=feedback[id]||{responses:0,total:0};
      feedback[id]={responses:old.responses+1,total:old.total+score};
      tx.update(ref,{feedback});
    }else if(input.action==="pilotCalls"){
      check(count(input.calls),"Enter the cumulative number of location enquiries.");
      tx.update(ref,{calls:input.calls});
    }else{
      const {normalizeKenyanPhone}=require("./payment-utils");
      const phone=normalizeKenyanPhone(input.phone);
      const id=household(uid,phone);
      check(phone&&cfg.eligible.includes(id)&&typeof input.confirmed==="boolean","Check this enrolled parent number.");
      const sms=new Set(cfg.sms);
      if(input.confirmed)sms.add(id);else sms.delete(id);
      tx.update(ref,{sms:[...sms]});
    }
  }
  audit("pilot",{window:input.from});
  return {};
}
module.exports={measure,household,pilot,dashboard};
