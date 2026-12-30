const {subscription,identifier,validRef,money,key,DAY}=require("./finance");
const {isOwner}=require("./access-policy");
const {clean}=require("./fleet-policy");
const plans=["pilot","small","standard","large"];
async function platform({db,request,input,check,deny,now,stamp}){
  if(!isOwner(request.auth))deny();
  const {target,action}=input;
  const actor=request.auth.uid;
  if(["candidate","evidence","signPhase"].includes(action))
    return require("./release").release({db,actor,input,now,check});
  if(action==="pilotSummary"){
    if(!identifier(target))deny();
    return db.runTransaction(async tx=>{
      const school=db.doc("schools/"+target);
      const profile=(await tx.get(school)).data();
      const review=(await tx.get(db.doc("school_verifications/"+target))).data();
      if(profile?.ownerUid!==target||review?.status!=="approved"||review.name!==profile.name||
        review.administrator!==profile.administrator)deny();
      const config=(await tx.get(school.collection("operations").doc("pilot"))).data();
      return {summary:await require("./pilot").dashboard(tx,school,config,check,require("./fleet-policy").day(now))};
    });
  }
  const list=async name=>(await db.collection(name).limit(201).get()).docs;
  if(action==="platform"){
    const schools=await list("school_verifications");
    check(schools.length<=200,"Pilot school limit reached.");
    const rows=await Promise.all(schools.map(async d=>{
      const review=d.data(),ref=db.doc("schools/"+d.id);
      const count=async name=>(await ref.collection(name).count().get()).data().count;
      const [record,students,buses,trips]=await Promise.all([db.doc("school_plans/"+d.id).get(),
        count("students"),count("buses"),count("trips")]);
      const plan=record.data();
      return {id:d.id,name:review.name,status:review.status,version:review.version??null,students,buses,trips,
        support:plan?.support||"",revenue:plan?.revenue||0,...{subscription:subscription(plan,now)}};
    }));
    const audit=await db.collection("school_audit").orderBy("at","desc").limit(30).get();
    const health=await db.collection("trip_notifications").where("at",">=",now-DAY).limit(501).get();
    return {schools:rows,audit:audit.docs.map(d=>({action:d.get("action"),school:d.get("uid"),at:d.get("at")?.toMillis?.()||0})),
      checked:health.size,failures:health.docs.filter(d=>d.get("failed")||d.get("unavailable")).length};
  }
  if(!identifier(target)||target===actor)deny();
  return db.runTransaction(async tx=>{
    const review=await tx.get(db.doc("school_verifications/"+target));
    check(review.get("status")==="approved","Choose an approved school.");
    const ref=db.doc("school_plans/"+target);
    const old=(await tx.get(ref)).data();
    if(action==="configurePlan"){
      check(plans.includes(input.plan)&&Number.isInteger(input.grace)&&input.grace>=0&&input.grace<=90&&
        typeof input.finance==="boolean"&&typeof input.suspended==="boolean","Check the plan and grace period.");
      tx.set(ref,{started:old?.started??now,grace:input.grace,plan:input.plan,suspended:input.suspended,
        finance:input.finance,support:clean(input.support,180)},{merge:true});
    }else if(action==="renewPlan"){
      const reference=clean(input.reference,48).toUpperCase();
      const {days,amount,discount}=input;
      check(old&&validRef(reference)&&money(amount)&&[30,90,120,365].includes(days)&&
        Number.isInteger(discount)&&discount>=0&&discount<100&&
        (old.paidUntil?discount===0:discount>0),"Check payment, duration and first-term discount.");
      const receipt=db.doc("plan_receipts/"+key(reference));
      check(!(await tx.get(receipt)).exists,"Renewal already recorded.");
      const paidUntil=Math.max(now,old.paidUntil||old.started+30*DAY)+days*DAY;
      tx.create(receipt,{target,actor,reference,amount,days,discount,paidUntil,at:now});
      tx.update(ref,{paidUntil,revenue:(old.revenue||0)+amount,renewal:null});
    }else deny();
    tx.create(db.collection("school_audit").doc(),{uid:target,actor,action,target,at:stamp()});
    return {};
  });
}
module.exports={platform};
