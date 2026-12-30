const tracking=require("./live-trip");
const travel=require("./travel-absence");
const {randomUUID} = require("node:crypto");
const {rosterKey} = require("./fleet-policy");
const {applyEvent, SafetyError, staff} = require("./trip-policy");
const {normalizeKenyanPhone} = require("./payment-utils");

function allowed(t, role, phone) {
  if (role==="owner") return true;
  if (role==="parent") return t.students.some(s=>s.guardian===phone);
  if (staff.includes(role)) return t[role]===phone;
  return ["attendant","driver"].includes(role) && t[role+"Phone"]===phone;
}

function view(t, role, phone, now) {
  const students=t.students.filter(s=>role!=="driver" && (role!=="parent" || s.guardian===phone));
  const inTransit=role!=="parent" || students.some(s=>["expected","aboard"].includes(s.state));
  const alerts=(t.alerts||[]).filter(a=>a.phones.includes(phone)||role==="owner").map(a=>{
    const source=a.type==="call_required"?t.alerts.find(item=>item.id===a.source):a;
    const unanswered=source?.phones.filter(p=>!source.ack.includes(p))||[];
    const call=!a.travel && source && !["resolved","replacement_confirmed"].includes(source.type) &&
      now-source.at>=60000 && unanswered.length>0;
    return {id:a.id,type:a.type,minutes:a.minutes??null,travel:!!a.travel,student:a.student,at:a.at,acknowledged:a.ack.includes(phone),call:!!call,
      pending:staff.includes(role)||role==="attendant"?unanswered:[]};
  });
  const visible = students.map(s=>({
    id:s.id,name:s.name,state:s.state,stop:s.stop||null,version:s.version,guardianName:s.guardianName,
    check:s.check||"",waitUntil:s.waitUntil||0,plan:s.plan,transferred:!!s.transferred,
    substitute:s.substitute?.name||"",verified:!!s.substitute?.verified
  }));
  return {id:t.id,plate:t.plate,bus:t.bus||null,tracking:tracking.live(t,role,phone,now),ending:!!t.ending,students:visible,alerts,
    coordinator:t.coordinator,replacement:t.replacement?.plate||"",
    sos:t.sos && inTransit?{category:t.sos.category,location:t.sos.location,at:t.sos.at}:null};
}

function enqueue(tx,db,schoolId,trip,messages){
  for(const m of messages) {
    const id=randomUUID();
    const travel=["approaching","arrived","route_deviation","diversion_review","route_approved","absence_received","reminder"].includes(m.type);
    const record={...m,id,travel,ack:[]};
    trip.alerts ||= [];
    if(travel){
      trip.alerts=trip.alerts.filter(a=>!a.travel|| (m.at-a.at<900000 &&
        !(a.student===m.student&&a.phones[0]===m.phones[0]&&a.type===m.type)));
    }
    trip.alerts.push(record);
    tx.create(db.collection("trip_notifications").doc(id),{...record,schoolId,tripId:trip.id});
    if(["no_collector","missing_child","inspect_bus","sos"].includes(m.type)){
      tx.create(db.collection("handover_deadlines").doc(),{
        schoolId,tripId:trip.id,student:m.student,alertId:id,due:m.at+60000
      });
    }
    if(m.type==="no_collector"){
      tx.create(db.collection("handover_deadlines").doc(id),{
        schoolId,tripId:trip.id,student:m.student,due:m.due
      });
    }
  }
}

function activeAlerts(t) {
  return (t.alerts||[]).filter(a=>{
    const s=t.students.find(x=>x.id===a.student);
    if (a.type==="call_required") return t.alerts.some(source=>source.id===a.source &&
      source.phones.some(phone=>!source.ack.includes(phone)) &&
      (source.type==="sos"?!!t.sos:source.type==="no_collector"?!!s?.waitUntil:
        s?.check && s.check!=="closed"));
    if (a.type==="sos") return !!t.sos;
    if (["no_collector","follow_plan"].includes(a.type)) return !!s?.waitUntil;
    if (["inspect_bus","missing_child"].includes(a.type)) return s?.check && s.check!=="closed";
    return true;
  });
}

const valid = id=>typeof id==="string" && /^[A-Za-z0-9_-]{1,128}$/.test(id);
function handler(db,{auth,HttpsError,now=Date.now,payments,requestHttp=fetch}){
  return async request=>{
    const {uid,token}=request.auth||{};
    const input=request.data||{};
    const {schoolId,role,action}=input;
    const phone=normalizeKenyanPhone(token?.phone_number);
    const deny=()=>{throw new HttpsError("permission-denied","Trip access unavailable.");};
    if(!valid(uid)||!valid(schoolId)||token?.firebase?.sign_in_provider!=="phone"||
       !phone||!["parent","driver","attendant",...staff].includes(role)) deny();
    const user=await auth.getUser(uid);
    if(user.disabled||normalizeKenyanPhone(user.phoneNumber)!==phone||
      !Number.isFinite(token.auth_time)||token.auth_time*1000<Date.parse(user.tokensValidAfterTime))deny();
    const school=db.doc("schools/"+schoolId);
    const response=await db.runTransaction(async tx=>{
      const roster=db.doc("school_roster/"+rosterKey(schoolId,phone,role));
      const member=(await tx.get(roster)).data();
      const profile=(await tx.get(school)).data();
      const review=(await tx.get(db.doc("school_verifications/"+schoolId))).data();
      if(member?.uid!==uid||!member.active||member.schoolId!==schoolId||member.role!==role||
        member.phone!==phone||profile?.ownerUid!==schoolId||review?.status!=="approved"||
        review.name!==profile.name||review.administrator!==profile.administrator)deny();
      const trips=school.collection("trips");
      if(payments){
        if(role!=="parent"||!["checkout","fees"].includes(action)||
           (await tx.get(db.doc("school_plans/"+schoolId))).get("finance")===false)deny();
        const gateway=require("./checkout");
        const mode=gateway.merchant(payments,schoolId)?.mode||null;
        if(action==="fees")return {mode};
        if(!mode||input.mode!==mode)deny();
        return gateway.reserve({db,tx,school,schoolId,input,uid,phone,deny,now:now(),env:payments});
      }
      if(action==="fees"){
        if(role!=="parent"||(await tx.get(db.doc("school_plans/"+schoolId))).get("finance")===false)deny();
        return require("./finance").family(tx,school,phone,now());
      }
      if(action==="schedule" || action==="absence"){
        if(role!=="parent")deny();
        const children=await tx.get(school.collection("students").where("guardian","==",phone));
        const students=children.docs.map(d=>({id:d.id,...d.data()}));
        const records=school.collection("absences");
        if(action==="schedule"){
          const notices=await tx.get(records.where("guardian","==",phone));
          return {students:students.map(s=>({id:s.id,name:s.name})),absences:notices.docs.map(d=>d.data())
            .filter(a=>a.until>=travel.day(now()))};
        }
        if(!valid(input.eventId))deny();
        const ref=records.doc(input.eventId);
        const prev=(await tx.get(ref)).data();
        if(prev){if(prev.guardian!==phone)deny();return {saved:true};}
        try{
          const row=travel.absence(input,students.find(s=>s.id===input.student),phone,travel.day(now()));
          const running=await tx.get(trips.where("state","==","active"));
          for(const doc of running.docs){
            const t={...doc.data(),id:doc.id};
            if(t.students && travel.apply(t,row)){
              enqueue(tx,db,schoolId,t,[{type:"absence_received",student:row.student,at:now(),phones:[t.attendantPhone,t.coordinator]}]);
              tx.update(doc.ref,{students:t.students,alerts:t.alerts});
            }
          }
          tx.create(ref,{...row,at:now()});
          return {saved:true};
        }catch(e){if(e instanceof SafetyError)throw new HttpsError("failed-precondition",e.message);throw e;}
      }
      if(action==="list"){
        const result=await tx.get(trips.where("state","==","active"));
        if(role==="parent"){
          const id=require("./pilot").household(schoolId,phone);
          const today=require("./fleet-policy").day(now());
          const trip=result.docs.map(d=>d.data()).find(t=>t.measuring&&t.pilotStart&&t.date===today&&
            t.students?.some(s=>s.guardian===phone&&tracking.active(s)));
          if(trip){
            const marker=school.collection("pilot_participation").doc(trip.pilotStart+"_"+id);
            if(!(await tx.get(marker)).exists)tx.create(marker,{window:trip.pilotStart,household:id});
          }
        }
        if(typeof input.device==="string" && input.device.length>=40 && input.device.length<=4096 &&
            input.device!==member.device)tx.update(roster,{device:input.device});
        return {trips:result.docs.map(d=>({...d.data(),id:d.id})).filter(t=>t.students && allowed(t,role,phone))
          .map(t=>view(t,role,phone,now())),now:now()};
      }
      if(!valid(input.trip)||(action!=="position"&&!valid(input.eventId)))deny();
      const ref=trips.doc(input.trip);
      if(action==="position"){
        if(!["driver","attendant"].includes(role))deny();
        const t=(await tx.get(ref)).data();
        if(t?.state!=="active"||!allowed(t,role,phone)||t.bus!==input.bus)deny();
        return writePosition(tx,db,schoolId,ref,t,input,role,now(),HttpsError);
      }
      const event=ref.collection("events").doc(input.eventId);
      const prior=(await tx.get(event)).data();
      if(prior){
        if(prior.uid!==uid||prior.action!==action||prior.role!==role||prior.student!==(input.student||null))deny();
        return {saved:true};
      }
      const t=(await tx.get(ref)).data();
      if(!t?.students||t.state!=="active"||!allowed(t,role,phone))deny();
      t.id=ref.id;
      const at=now();
      if(action==="ack"){
        const alert=t.alerts?.find(a=>a.id===input.alert && a.phones.includes(phone));
        if(!alert)deny();
        if(!alert.ack.includes(phone))alert.ack.push(phone);
      }else{
        try{
          const messages=["message","approveRoute","saveAlternative","useAlternative","divert","preferences"].includes(action)?
            tracking.interact(t,input,{uid,role,phone},at):applyEvent(t,input,{uid,role,phone},at);
          t.alerts=activeAlerts(t);
          enqueue(tx,db,schoolId,t,messages);
        }catch(e){
          if(e instanceof SafetyError)throw new HttpsError("failed-precondition",e.message);
          throw e;
        }
      }
      t.alerts=activeAlerts(t);
      tx.set(ref,t);
      tx.create(event,{uid,role,action,at,
        capturedAt:Number.isSafeInteger(input.capturedAt)?input.capturedAt:null,student:input.student||null,
        version:input.version??null,category:action==="sos"?input.category:null,alert:action==="ack"?input.alert:null,
        location:action==="sos"?t.sos.location:null, plate:t.plate,
        collectedBy:action==="release"?t.students.find(s=>s.id===input.student).collectedBy:null,
        detail:action==="resolveSOS"?input.detail.trim():null});
      return {saved:true};
    });
    if(payments&&action==="checkout"){
      try{return await require("./checkout").begin(db,response,phone,payments,requestHttp);}
      catch{throw new HttpsError("unavailable","Checkout unavailable. Check your receipts before retrying.");}
    }
    return response;
  };
}


function writePosition(tx,db,schoolId,ref,t,input,role,at,HttpsError){
  t.id=ref.id;
  try{
    const messages=tracking.record(t,input,role,at);
    enqueue(tx,db,schoolId,t,messages);
    tx.set(ref,t);
    return {saved:true};
  }catch(e){if(e instanceof SafetyError)throw new HttpsError("failed-precondition",e.message);throw e;}
}

// Provision a dedicated Firebase Auth identity per tracker outside the client.
// The current server-side claims must match the token even after reassignment.
function tracker(db,{auth,HttpsError,now=Date.now}){
  return async request=>{
    const {uid,token}=request.auth||{};
    const {schoolId,bus}=request.data||{};
    const deny=()=>{throw new HttpsError("permission-denied","Device assignment unavailable.");};
    if(!uid||!valid(schoolId)||!valid(bus)||token?.trackerSchool!==schoolId||token.trackerBus!==bus)deny();
    const device=await auth.getUser(uid);
    if(device.disabled || device.customClaims?.trackerSchool!==schoolId||device.customClaims?.trackerBus!==bus||
      !Number.isFinite(token.auth_time)||token.auth_time*1000<Date.parse(device.tokensValidAfterTime))deny();
    const school=db.doc("schools/"+schoolId);
    return db.runTransaction(async tx=>{
      const profile=(await tx.get(school)).data();
      const review=(await tx.get(db.doc("school_verifications/"+schoolId))).data();
      if(profile?.ownerUid!==schoolId||review?.status!=="approved"||review.name!==profile.name||
        review.administrator!==profile.administrator)deny();
      const active=await tx.get(school.collection("trips").where("state","==","active"));
      const target=active.docs.find(d=>d.get("bus")===bus&&d.get("useTracker")===true);
      if(!target)deny();
      return writePosition(tx,db,schoolId,target.ref,target.data(),request.data,"tracker",now(),HttpsError);
    });
  };
}
module.exports={handler,tracker,enqueue,activeAlerts,view,allowed};
