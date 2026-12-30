const {randomUUID}=require("node:crypto");
const {key,identifier,money,validRef}=require("./finance");
const endpoints={sandbox:"https://cybqa.pesapal.com/pesapalv3/api",live:"https://pay.pesapal.com/v3/api"};
const uuid=v=>typeof v==="string"&&/^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(v);
const ensure=ok=>{if(!ok)throw Error("Unable to verify payment");};
function merchant(env,schoolId){
  if(!identifier(schoolId))return null;
  try{
    const config=JSON.parse(env.SAFIRI_PESAPAL_JSON||"{}");
    if(!Object.hasOwn(config,schoolId))return null;
    const m=config[schoolId];
    if(!["sandbox","live"].includes(m.mode)||!m.consumerKey||!m.consumerSecret||!uuid(m.ipnId)||
      (m.mode==="live"&&env.SAFIRI_ENABLE_LIVE!=="yes")||new URL(m.callback).protocol!=="https:")return null;
    return {...m,base:endpoints[m.mode],account:key(m.mode,m.consumerKey)};
  }catch{return null;}
}
async function api(m,path,payload,request){
  async function call(route,body,token){
    const headers={Accept:"application/json","Content-Type":"application/json"};
    if(token)headers.Authorization="Bearer "+token;
    const response=await request(m.base+route,{headers,redirect:"error",method:body?"POST":"GET",
      body:body?JSON.stringify(body):undefined,signal:AbortSignal.timeout(12000)});
    ensure(response.ok);
    const result=await response.json();
    ensure(result&&!result.error&&(result.status==null||String(result.status)==="200"));
    return result;
  }
  const auth=await call("/Auth/RequestToken",{consumer_key:m.consumerKey,consumer_secret:m.consumerSecret});
  ensure(typeof auth.token==="string"&&auth.token.length>0);
  return call(path,payload,auth.token);
}
async function reserve({db,tx,school,schoolId,input,uid,phone,deny,now,env}){
  const m=merchant(env,schoolId);
  if(!m||!identifier(input.invoice)||!money(input.amount))deny();
  const bill=(await tx.get(school.collection("fees").doc(input.invoice))).data();
  if(!bill||bill.guardian!==phone||bill.total-bill.paid<input.amount)deny();
  const student=await tx.get(school.collection("students").doc(bill.student));
  if(student.get("guardian")!==phone)deny();
  const lock=db.doc("fee_checkout_locks/"+key(schoolId,bill.id,m.mode));
  const current=(await tx.get(lock)).data();
  if(current){
    const prior=(await tx.get(db.doc("fee_checkouts/"+current.id))).data();
    if(!prior||prior.uid!==uid||prior.account!==m.account)deny();
    if(!["failed","testComplete","posted"].includes(prior.status)){
      if(prior.status!=="created"||prior.amount!==input.amount)deny();
      return prior;
    }
  }
  const row={id:randomUUID(),invoice:bill.id,amount:input.amount,schoolId,uid,account:m.account,
    mode:m.mode,at:now,status:"created"};
  tx.create(db.doc("fee_checkouts/"+row.id),row);
  tx.set(lock,{id:row.id});
  return row;
}
async function begin(db,row,phone,env,request=fetch){
  const m=merchant(env,row.schoolId);
  ensure(m&&row.account===m.account);
  const result=await api(m,"/Transactions/SubmitOrderRequest",{id:row.id,currency:"KES",amount:row.amount,
    description:"School transport",callback_url:m.callback,notification_id:m.ipnId,
    billing_address:{phone_number:phone,country_code:"KE"}},request);
  const url=new URL(result.redirect_url);
  ensure(result.merchant_reference===row.id&&uuid(result.order_tracking_id)&&url.origin===new URL(m.base).origin&&
    !url.username&&!url.password&&url.searchParams.get("OrderTrackingId")===result.order_tracking_id);
  await db.runTransaction(async tx=>{
    const ref=db.doc("fee_checkouts/"+row.id);
    const latest=(await tx.get(ref)).data();
    ensure(latest?.status==="created"&&(!latest.tracking||latest.tracking===result.order_tracking_id));
    tx.update(ref,{tracking:result.order_tracking_id});
  });
  return {url:url.href,mode:m.mode};
}
function classify(order,data){
  ensure(data.order_tracking_id===order.tracking&&data.merchant_reference===order.id);
  if(data.status_code===0)return "pending";
  if(data.status_code===2)return "failed";
  if(data.status_code===3)return "review";
  ensure(data.status_code===1&&data.currency==="KES"&&typeof data.amount==="number"&&data.amount===order.amount&&
    typeof data.confirmation_code==="string"&&validRef(data.confirmation_code.toUpperCase()));
  const method=String(data.payment_method).toUpperCase().replace(/[ -]/g,"");
  if(["MPESA","SAFARICOM","SAFARICOMMPESA"].includes(method))return "mpesa";
  if(["VISA","MASTERCARD","AMEX","AMERICANEXPRESS"].includes(method))return "card";
  if(["BANK","BANKTRANSFER","PESALINK"].includes(method))return "bank";
  return "review";
}
async function verify(db,id,tracking,env,request=fetch){
  ensure(uuid(id)&&uuid(tracking));
  const ref=db.doc("fee_checkouts/"+id);
  const row=(await ref.get()).data();
  ensure(row?.tracking===tracking);
  const m=merchant(env,row.schoolId);
  ensure(m&&row.account===m.account);
  const data=await api(m,"/Transactions/GetTransactionStatus?orderTrackingId="+tracking,null,request);
  const result=classify(row,data);
  if(result==="pending")return;
  await db.runTransaction(async tx=>{
    const current=(await tx.get(ref)).data();
    ensure(current?.tracking===tracking&&current.account===m.account);
    if(result==="review"){tx.update(ref,{status:"review"});return;}
    if(["posted","submitted","testComplete","review"].includes(current.status))return;
    if(result==="failed"){tx.update(ref,{status:"failed"});return;}
    const reference=data.confirmation_code.toUpperCase();
    if(m.mode==="sandbox"){
      tx.update(ref,{status:"testComplete",reference,channel:result});
      return;
    }
    const event=db.doc("verified_transport_settlements/"+key("pesapal",m.account,reference));
    const previous=(await tx.get(event)).data();
    if(previous&&previous.checkout!==id){tx.update(ref,{status:"review"});return;}
    if(!previous)tx.create(event,{schoolId:row.schoolId,invoice:row.invoice,kind:"payment",amount:row.amount,
      status:"verified",reference,channel:result,checkout:id});
    tx.update(ref,{status:"submitted",reference});
  });
}
module.exports={merchant,reserve,begin,verify,classify};
