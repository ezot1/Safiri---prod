const {day,dateOK,clean}=require("./fleet-policy");
const {identifier}=require("./finance");
function aggregate(trips,entries,bills,costs,from,until){
  const months=new Map(),routes=new Map(),drivers=new Map();
  function group(map,name){
    if(!map.has(name))map.set(name,{name,trips:0,boarded:0,absent:0,late:0,unknown:0,incidents:0,messages:0,fees:0,refunds:0,fuel:0,maintenance:0,billed:0});
    return map.get(name);
  }
  const inRange=d=>dateOK(d)&&d>=from&&d<=until;
  const month=d=>group(months,d.slice(0,7));
  const history=[];
  for(const t of trips.filter(t=>inRange(t.date))){
    const route=(t.route||[]).map(p=>p.name).join(" → ")||t.plate;
    const boarded=(t.students||[]).filter(s=>["aboard","released","confirmed"].includes(s.state)).length;
    const absent=(t.students||[]).filter(s=>s.state==="absent").length;
    const messages=(t.chat||[]).filter(m=>m.role==="parent").length;
    history.push({date:t.date,bus:t.plate,driver:t.driverName,route,state:t.state,boarded,absent,delay:t.delay??null});
    for(const r of [month(t.date),group(routes,route),group(drivers,t.driverName||"Unassigned")]){
      r.trips++;r.boarded+=boarded;r.absent+=absent;r.messages+=messages;
      if(t.delay>0)r.late++;
      if(t.delay==null)r.unknown++;
      r.incidents+=t.incidentCount??Number(!!t.sos);
    }
  }
  for(const e of entries.filter(e=>inRange(e.date))){
    if(e.amount>0)month(e.date).fees+=e.amount;
    else month(e.date).refunds-=e.amount;
  }
  for(const i of bills.filter(i=>inRange(i.issued)))month(i.issued).billed+=i.total;
  for(const c of costs.filter(c=>inRange(c.date)))month(c.date)[c.kind]+=c.amount;
  return {months:[...months.values()].sort((a,b)=>a.name.localeCompare(b.name)),drivers:[...drivers.values()],
    routes:[...routes.values()],history:history.sort((a,b)=>b.date.localeCompare(a.date))};
}
async function schoolReports({tx,collection,check,read,input,today,audit,plan}){
  if(input.action==="addCost"){
    const {bus,kind,date,amount}=input;
    const reference=clean(input.reference,48).toUpperCase();
    const {key,validRef,money}=require("./finance");
    check(validRef(reference)&&identifier(bus)&&["fuel","maintenance"].includes(kind)&&dateOK(date)&&date<=today&&money(amount),
      "Check the cost, date, reference and vehicle.");
    check((await tx.get(collection("buses").doc(bus))).exists,"Vehicle unavailable.");
    const ref=collection("costs").doc(key(reference));
    check(!(await tx.get(ref)).exists,"Cost already recorded.");
    tx.create(ref,{bus,kind,date,amount,reference});
    audit(ref.id);
    return {};
  }
  const {from,until}=input;
  check(dateOK(from)&&dateOK(until)&&from<=until&&until<=today,"Check report dates.");
  const trips=await tx.get(collection("trips").where("date",">=",from).where("date","<=",until).limit(2001));
  check(trips.size<=2000,"Choose a shorter period.");
  return {...aggregate(trips.docs.map(d=>d.data()),plan.finance?await read("feeEntries"):[],
    plan.finance?await read("fees"):[],plan.finance?await read("costs"):[],from,until),plan};
}
module.exports={aggregate,schoolReports};
