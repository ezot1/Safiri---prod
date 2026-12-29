const {FRESH}=require("./live-trip");
const {rosterKey}=require("./fleet-policy");
const {dispatchParentChannelBridge}=require("./notification-bridge");
const {enqueue}=require("./school-trips");

function recipient(t,phone){
  if(t.driverPhone===phone)return "driver";
  if(t.attendantPhone===phone)return "attendant";
  if(t.coordinator===phone)return "coordinator";
  if(t.headteacher===phone)return "headteacher";
  if(t.students.some(s=>s.guardian===phone))return "parent";
}

async function deadlines(db, now=Date.now()){
  const due=await db.collection("handover_deadlines").where("due","<=",now).limit(200).get();
  for(const task of due.docs)await db.runTransaction(async tx=>{
    const row=(await tx.get(task.ref)).data();
    if(!row)return;
    const ref=db.doc("schools/"+row.schoolId+"/trips/"+row.tripId);
    const t=(await tx.get(ref)).data();
    const s=t?.students?.find(x=>x.id===row.student);
    if(row.alertId && t?.state==="active"){
      const alert=t.alerts?.find(a=>a.id===row.alertId);
      if(alert && alert.phones.some(p=>!alert.ack.includes(p))){
        t.id=ref.id;
        enqueue(tx,db,row.schoolId,t,[{type:"call_required",source:alert.id,student:alert.student,at:now,
          phones:[t.attendantPhone,t.coordinator]}]);
        tx.update(ref,{alerts:t.alerts});
      }
    } else if(!row.alertId && t?.state==="active" && s?.state==="aboard" && s.waitUntil===row.due){
      t.id=ref.id;
      enqueue(tx,db,row.schoolId,t,[{type:"follow_plan",student:s.id,at:now,
        phones:[...new Set([s.guardian,t.attendantPhone,t.coordinator,t.headteacher])]}]);
      tx.update(ref,{alerts:t.alerts});
    }
    tx.delete(task.ref);
  });
}

async function deliverTrip(db,messaging,ref,now=Date.now(),send=dispatchParentChannelBridge){
  const row=(await ref.get()).data();
  if(!row || now-row.at>600000 || row.completed)return;
  const {schoolId,tripId}=row;
  const school=db.doc("schools/"+schoolId);
  const t=(await school.collection("trips").doc(tripId).get()).data();
  const review=(await db.doc("school_verifications/"+schoolId).get()).data();
  const profile=(await school.get()).data();
  if(!profile||review?.status!=="approved"||review.name!==profile.name||
    review.administrator!==profile.administrator||!t?.alerts?.some(a=>a.id===row.id)||
    (t.state!=="active" && row.type!=="resolved"))return;
  // External notifications contain no names, school, GPS or stop details.
  const arrival=["approaching","arrived","reminder"].includes(row.type);
  const timed=arrival && row.type!=="reminder";
  const expiresAt=(row.fixAt??row.at)+FRESH;
  if(timed && (now>=expiresAt || (row.bus!=null && row.bus!==t.bus)))return;
  if(arrival && (!t.students.some(s=>s.id===row.student && ["expected","aboard"].includes(s.state) &&
      row.phones.includes(s.guardian))))return;
  const message=arrival?(row.type==="reminder"?"Safiri: Trip started. Please prepare for pickup. / Safari imeanza.":
    row.minutes===0?"Safiri: Bus at your stop. / Basi limefika.":
      "Safiri: Bus ETA about "+row.minutes+" min. / Basi litafika baada ya takriban dakika "+row.minutes+"."):
    "Safiri: "+row.type.replaceAll("_"," ")+". Open Safiri and check the trip. Contact the school if offline.";
  const failed=[];
  const recipients=await Promise.all(row.phones.map(async phone=>{
    const role=recipient(t,phone);
    if(!role)return null;
    const link=(await db.doc("school_roster/"+rosterKey(schoolId,phone,role)).get()).data();
    return link?.active && link.uid?{phone,link}:null;
  }));
  const tasks=[];
  for(const item of recipients.filter(Boolean)){
    const {phone,link}=item;
    tasks.push(send({phone,channel:"SMS",message,metadata:{eventId:row.id},
      fetchImpl:(url,opts)=>fetch(url,{...opts,signal:AbortSignal.timeout(10000)})})
      .then(result=>{if(!result?.sms?.delivered)failed.push("sms");}).catch(()=>failed.push("sms")));
    if(link.device)tasks.push(messaging.send({token:link.device,
      notification:{title:"Safiri",body:arrival?message:"Trip update. Open Safiri to review."},
      android:{priority:"high",ttl:timed?expiresAt-now:arrival?FRESH:600000,notification:{tag:row.id}},
      data:{type:"school_trip",recipientUid:link.uid,eventId:row.id}
    }).catch(()=>failed.push("push")));
    else failed.push("push");
  }
  await Promise.all(tasks);
  await ref.update({completed:true,failed:failed.length,unavailable:recipients.filter(x=>!x).length});
  if(failed.length || recipients.some(x=>!x))console.warn("Trip notification channel unavailable", {failures:failed.length});
}
module.exports={deliverTrip,deadlines};
