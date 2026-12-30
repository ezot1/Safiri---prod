const {randomUUID,createHash}=require("node:crypto");
const {clean,dateOK,day}=require("./fleet-policy");
const DAY=86400000;
const key=(...parts)=>createHash("sha256").update(JSON.stringify(parts)).digest("hex");
const money=n=>Number.isSafeInteger(n)&&n>0&&n<=10000000;
const identifier=v=>typeof v==="string"&&/^[A-Za-z0-9_-]{1,128}$/.test(v);
const validRef=v=>typeof v==="string"&&/^[A-Z0-9][A-Z0-9_-]{3,47}$/.test(v);
const sum=(rows,field)=>rows.reduce((n,r)=>n+r[field],0);
function subscription(row,now){
  if(!row)return {status:"pilot",restricted:false,finance:true};
  const end=row.paidUntil||row.started+30*DAY;
  const grace=row.grace??14;
  const status=row.suspended?"suspended":now<end?(row.paidUntil?"active":"trial"):now<end+grace*DAY?"grace":"expired";
  return {status,restricted:["suspended","expired"].includes(status),finance:row.finance!==false,
    end:day(end),grace,days:Math.ceil((end-now)/DAY),plan:row.plan,renewal:row.renewal||null};
}
function report(invoices,entries,today){
  const posted=new Map();
  for(const e of entries)posted.set(e.invoice,(posted.get(e.invoice)||0)+e.amount);
  const billed=sum(invoices,"total"),net=sum(entries,"amount");
  const unmatched=invoices.filter(i=>i.paid!==(posted.get(i.id)||0)).length;
  const ids=new Set(invoices.map(i=>i.id));
  return {billed,net,balance:billed-net,overdue:invoices.reduce((n,i)=>n+(i.due<today?i.total-i.paid:0),0),
    discrepancies:unmatched+entries.filter(e=>!ids.has(e.invoice)).length,
    unreconciled:entries.filter(e=>!e.reconciled).length};
}
function statement(i,today){
  return {id:i.id,name:i.name,term:i.term,due:i.due,total:i.total,paid:i.paid,balance:i.total-i.paid,
    status:i.total===i.paid?"Paid":i.due<today?"Overdue":i.paid?"Part paid":"Open",reminder:i.reminder||null};
}
async function family(tx,school,phone,now){
  const list=await tx.get(school.collection("fees").where("guardian","==",phone));
  const ledger=await tx.get(school.collection("feeEntries").where("guardian","==",phone));
  const students=await tx.get(school.collection("students").where("guardian","==",phone));
  const current=new Set(students.docs.map(d=>d.id));
  const invoices=list.docs.filter(d=>current.has(d.get("student"))).map(d=>statement(d.data(),day(now)));
  const ids=new Set(invoices.map(i=>i.id));
  const receipts=ledger.docs.map(d=>d.data()).filter(e=>ids.has(e.invoice))
    .map(({invoice,receipt,amount,channel,date})=>({invoice,receipt,amount,channel,date}));
  return {invoices,receipts};
}
async function finance({input,tx,collection,read,check,audit,now,today,plan,uid}){
  const {action}=input;
  if(action==="finance"){
    const bills=await read("fees"),entries=await read("feeEntries");
    return {invoices:bills.map(i=>statement(i,today)),entries:entries.map(({guardian,...r})=>r),
      summary:report(bills,entries,today),plan};
  }
  if(action==="issueFee"){
    const term=clean(input.term,60);
    check(term&&identifier(input.student)&&money(input.amount)&&dateOK(input.due),"Check the student, term, due date and whole KES amount.");
    const s=(await tx.get(collection("students").doc(input.student))).data();
    check(s?.guardian,"Select an enrolled student.");
    const id=key(input.student,term.toLowerCase().replace(/\s+/g," ")).slice(0,20);
    const ref=collection("fees").doc(id);
    check(!(await tx.get(ref)).exists,"This term already has an invoice for this student.");
    tx.create(ref,{id,student:input.student,guardian:s.guardian,name:s.name,term,total:input.amount,paid:0,
      due:input.due,issued:today,actor:uid});
    audit(id);
    return {id};
  }
  if(action==="reconcile"){
    check(identifier(input.entry),"Choose a ledger item.");
    const ref=collection("feeEntries").doc(input.entry);
    const e=(await tx.get(ref)).data();
    check(e&&e.reference===input.reference?.trim?.().toUpperCase()&&e.amount===input.amount,
      "The signed amount and reference must match the statement.");
    if(!e.reconciled){
      tx.update(ref,{reconciled:true,checkedAt:now,checkedBy:uid});
      audit(e.receipt);
    }
    return {receipt:e.receipt};
  }
  check(identifier(input.invoice),"Choose an invoice.");
  const ref=collection("fees").doc(input.invoice);
  const i=(await tx.get(ref)).data();
  check(i,"Invoice unavailable.");
  if(action==="remindFee"){
    check(i.paid<i.total&&i.reminder!==today,"Already paid or reminded today.");
    tx.update(ref,{reminder:today});
    audit(i.id);
    return {};
  }
  const refund=action==="refundFee";
  const reference=clean(input.reference,48).toUpperCase();
  check(["mpesa","bank","card"].includes(input.channel)&&validRef(reference)&&money(input.amount),
    "Use a valid statement reference and a positive whole KES amount.");
  const id=key(input.channel,reference),entry=collection("feeEntries").doc(id);
  const prev=(await tx.get(entry)).data();
  const amount=refund?-input.amount:input.amount;
  const original=refund?input.original:null;
  if(prev){
    check(prev.invoice===i.id&&prev.amount===amount&&prev.original===original,"Reference already used for a different transaction.");
    return {receipt:prev.receipt,duplicate:true};
  }
  check(i.paid+amount>=0&&i.paid+amount<=i.total,"Amount exceeds the outstanding or refundable balance.");
  if(refund){
    check(identifier(original),"Choose the original payment.");
    const payment=collection("feeEntries").doc(original);
    const p=(await tx.get(payment)).data();
    check(p&&p.invoice===i.id&&p.channel===input.channel&&p.amount-(p.refunded||0)>=input.amount,
      "Check the original payment, channel and remaining refundable amount.");
    tx.update(payment,{refunded:(p.refunded||0)+input.amount});
  }
  const receipt=randomUUID();
  tx.create(entry,{invoice:i.id,guardian:i.guardian,amount,reference,original,receipt,channel:input.channel,
    date:today,at:now,reconciled:false,actor:uid});
  tx.update(ref,{paid:i.paid+amount});
  audit(receipt,{invoice:i.id,amount});
  return {receipt};
}
module.exports={finance,subscription,report,statement,family,identifier,key,money,validRef,DAY};
