const {DAY,subscription}=require("./finance");
const {day}=require("./fleet-policy");
const {schoolReports}=require("./reports");
function period(now,frequency){
  const date=day(now),today=Date.parse(date);
  if(frequency==="weekly"&&new Date(today).getUTCDay()!==1)return null;
  if(frequency==="monthly"&&!date.endsWith("-01"))return null;
  if(!["weekly","monthly"].includes(frequency))return null;
  const until=day(today-DAY);
  return {from:frequency==="weekly"?day(today-7*DAY):until.slice(0,7)+"-01",until};
}
function permitted(user,record,review,profile){
  return !!user?.uid&&user.uid===profile?.ownerUid&&!user.disabled&&user.emailVerified===true&&
    !!user.email&&user.email===record.email&&review?.status==="approved"&&review.administrator===profile.administrator&&
    review.name===profile.name&&(!review.email||review.email===user.email);
}
async function sendOne(db,auth,ref,send,now){
  const uid=ref.id;
  const user=await auth.getUser(uid);
  const packet=await db.runTransaction(async tx=>{
    const schedule=(await tx.get(ref)).data();
    const dates=period(now,schedule?.frequency);
    if(!dates||schedule.last===dates.until)return null;
    const school=db.doc("schools/"+uid);
    const profile=(await tx.get(school)).data();
    const review=(await tx.get(db.doc("school_verifications/"+uid))).data();
    if(!permitted(user,schedule,review,profile))return null;
    const plan=subscription((await tx.get(db.doc("school_plans/"+uid))).data(),now);
    const collection=name=>school.collection(name);
    const read=async name=>{
      const rows=await tx.get(collection(name).limit(2001));
      if(rows.size>2000)throw Error("Pilot report limit exceeded");
      return rows.docs.map(d=>d.data());
    };
    const report=await schoolReports({tx,collection,read,check:ok=>{if(!ok)throw Error("Invalid report");},
      input:dates,today:day(now),plan});
    const lines=report.months.map(m=>m.name+" | Trips "+m.trips+" | Boarded "+m.boarded+
      " | Absent "+m.absent+" | Delayed "+m.late+" | SOS "+m.incidents+
      (plan.finance?" | Net fees KES "+(m.fees-m.refunds)+" | Costs KES "+(m.fuel+m.maintenance):""));
    return {id:uid+"-"+dates.until,to:user.email,until:dates.until,
      subject:"Safiri school summary "+dates.from+" to "+dates.until,
      text:[...lines,"Subscription "+plan.status+(plan.end?" until "+plan.end:"")].join("\n")};
  });
  if(!packet)return false;
  await send(packet);
  await db.runTransaction(async tx=>{
    const current=(await tx.get(ref)).data();
    if(current?.email===packet.to)tx.update(ref,{last:packet.until});
  });
  return true;
}
async function scheduled(db,auth,env=process.env,now=Date.now()){
  const {REPORT_MAIL_URL:url,REPORT_MAIL_TOKEN:token}=env;
  if(!url||!token||new URL(url).protocol!=="https:")return;
  const rows=await db.collection("report_schedules").where("frequency","in",["weekly","monthly"]).get();
  const send=async packet=>{
    const response=await fetch(url,{method:"POST",redirect:"error",signal:AbortSignal.timeout(10000),
      headers:{"Content-Type":"application/json",Authorization:"Bearer "+token,"Idempotency-Key":packet.id},
      body:JSON.stringify(packet)});
    if(!response.ok)throw Error("Mail service rejected request");
  };
  for(const ref of rows.docs){
    try{await sendOne(db,auth,ref.ref,send,now);}
    catch{console.warn("School summary unavailable");}
  }
}
module.exports={period,permitted,sendOne,scheduled};
