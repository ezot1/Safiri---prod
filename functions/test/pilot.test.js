const test=require("node:test");
const assert=require("node:assert/strict");
const {measure}=require("../src/pilot");
const {record}=require("../src/live-trip");
const {release,gates}=require("../src/release");
const date="2027-02-02";
const config={from:"2027-02-01",until:"2027-02-07",baselineCalls:8,baselineTrips:8,calls:1,
  eligible:["a","b","c"],sms:["a","c","outsider"]};
const trip={date,state:"finished",students:[{state:"released",collectedBy:"Guardian"}],pilotViews:["a","b"],
  route:[{predictedAt:10000,firstEta:100000,arrived:400000}]};
test("count unresolved trips, missing forecasts and missing arrivals, deduplicating channels",()=>{
  const summary=measure([trip,{...trip,state:"active",ending:true,students:[{state:"aboard"}],
    route:[{arrived:400000},{predictedAt:1,firstEta:120000}]}],config,date);
  assert.equal(summary.accountability.value,50);
  assert.equal(summary.accuracy.numerator,1);
  assert.equal(summary.accuracy.denominator,3);
  assert.equal(summary.missingPrediction,1);
  assert.equal(summary.missingArrival,1);
  assert.equal(summary.enquiries.value,50);
  assert.equal(summary.enquiries.met,true);
  assert.deepEqual([summary.adoption.value,summary.app,summary.sms],[100,2,2]);
  assert.ok(!JSON.stringify(summary).includes("Guardian"));
});
test("no false pass on zero data, overdue journeys or incomplete route history",()=>{
  const empty=measure([],{...config,eligible:[],baselineCalls:0},date);
  for(const k of ["accountability","accuracy","enquiries","adoption"])assert.equal(empty[k].met,null);
  const active={...trip,state:"active",students:[{state:"aboard"}],route:[]};
  assert.equal(measure([active],config,date).accountability.denominator,0);
  const next=measure([active,trip],config,"2027-02-03");
  assert.equal(next.unresolved,1);
  assert.equal(next.accuracy.met,false);
  assert.equal(measure([{...trip,students:[{state:"confirmed",check:"closed"}]}],config,date).unresolved,1);
});
test("first ETA is immutable across changes in speed and skipped on first-fix arrival",()=>{
  const build=()=>({bus:"b",measuring:true,route:[{id:"s",lat:0,lng:0}],students:[{state:"expected",stop:"s",guardian:"p"}]});
  const fix=(t,at,lng,speed)=>record(t,{bus:"b",at,lat:0,lng,speed,accuracy:10},"driver",at);
  const t=build();
  fix(t,10000,.03,5);
  const eta=t.route[0].firstEta;
  assert.ok(eta>10000);
  fix(t,30000,.003,20);
  fix(t,80000,0,0);
  assert.equal(t.route[0].firstEta,eta);
  const noPrediction=build();
  fix(noPrediction,10000,0,0);
  assert.equal(noPrediction.route[0].firstEta,undefined);
});
test("candidate history requires every gate, in order, and reopens on regression",async()=>{
  let state;
  const ref={collection:()=>({doc:()=>({})})};
  const db={collection:()=>({doc:()=>ref}),runTransaction:fn=>fn({get:async()=>({data:()=>structuredClone(state)}),
    set:(_,row)=>{state=row;},create:()=>{}})};
  const check=ok=>assert.ok(ok);
  const submit=(action,phase,extra={})=>release({db,check,actor:"tester",now:1,input:{action,build:"build1234",phase,
    revision:state?.revision||0,...extra}});
  const evidence={device:"test device",proof:"mock record",result:"pass"};
  await assert.rejects(submit("signPhase",1));
  for(const [n,names] of Object.entries(gates)){
    for(const gate of names)await submit("evidence",+n,{...evidence,gate});
    await submit("signPhase",+n);
  }
  assert.equal((await submit("candidate")).complete,true);
  const result=await submit("evidence",3,{...evidence,gate:gates[3][0],result:"fail",defect:"Offline sync"});
  assert.deepEqual(result.phases.map(p=>!!p.signed),[true,true,false,false,false,false]);
});
