// Server-only inbox. A trusted adapter verifies settlement with the provider
// and maps the merchant account to the school before creating an event.
const {finance,identifier}=require("./finance");
const {day}=require("./fleet-policy");
class InvalidSettlement extends Error {}
async function settle(db,eventRef,now=Date.now()){
  return db.runTransaction(async tx=>{
    const event=(await tx.get(eventRef)).data();
    if(!event||event.status!=="verified")return;
    const {schoolId,invoice,channel,amount,reference,kind,original}=event;
    const check=(ok,message)=>{if(!ok)throw new InvalidSettlement(message);};
    try{
      check(identifier(schoolId)&&identifier(invoice)&&["payment","refund"].includes(kind),"Invalid event.");
      const school=db.doc("schools/"+schoolId);
      const review=(await tx.get(db.doc("school_verifications/"+schoolId))).data();
      const profile=(await tx.get(school)).data();
      check(profile?.ownerUid===schoolId&&review?.status==="approved"&&review.name===profile.name&&
        review.administrator===profile.administrator,"School verification required.");
      const action=kind==="payment"?"payFee":"refundFee";
      const actor="provider:"+channel;
      const result=await finance({tx,now,today:day(now),uid:actor,check,
        collection:name=>school.collection(name),input:{action,invoice,amount,channel,reference,original},
        audit:(target,extra)=>tx.create(db.collection("school_audit").doc(),
          {uid:schoolId,actor,action,target,...extra,at:new Date(now)})});
      if(identifier(event.checkout))tx.update(db.doc("fee_checkouts/"+event.checkout),{status:"posted"});
      tx.update(eventRef,{status:"posted",receipt:result.receipt,duplicate:!!result.duplicate,processed:now});
    }catch(e){
      if(!(e instanceof InvalidSettlement))throw e;
      if(identifier(event.checkout))tx.update(db.doc("fee_checkouts/"+event.checkout),{status:"review"});
      tx.update(eventRef,{status:"review",reason:e.message,processed:now});
    }
  });
}
module.exports={settle};
