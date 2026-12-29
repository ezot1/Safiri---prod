const test=require("node:test");
const assert=require("node:assert/strict");
const {record,live,interact,snapshotRoute,source}=require("../src/live-trip");
const {absence,matches,apply}=require("../src/travel-absence");
const trip=()=>({id:"t",bus:"b",coordinator:"c",headteacher:"h",driverPhone:"d",attendantPhone:"a",
  students:[{id:"1",guardian:"p",stop:"A",state:"expected",version:0},
    {id:"2",guardian:"q",stop:"B",state:"expected",version:0}],
  route:[{id:"A",lat:0,lng:0,name:"A"},{id:"B",lat:0,lng:0.02,name:"B"}]});
const push=(t,at,lng,who="driver",speed=10)=>record(t,{at,bus:t.bus,accuracy:10,speed,lat:0,lng},who,at);
const parent=(t,at=50000)=>live(t,"parent","p",at);
test("source priority, backup, stale ETA and recovery after replacement",()=>{
  const t=trip();
  push(t,10000,-0.1);
  push(t,40000,-0.1,"attendant");
  assert.equal(parent(t).fix.source,"driver");
  assert.equal(parent(t,60000).fix.source,"attendant");
  assert.equal(parent(t,90000).fresh,false);
  assert.equal(parent(t,90000).stops[0].minutes,null);
  push(t,100000,-0.1,"driver");
  assert.equal(parent(t,100000).fix.source,"driver");
  t.useTracker=true;
  push(t,110000,-0.1,"tracker");
  assert.equal(source(t,110000).source,"tracker");
  t.bus="new";
  assert.equal(source(t,120000),null);
});
test("invalid and stale fixes cannot revive an ETA",()=>{
  for(const patch of [{at:1},{accuracy:101},{lat:92},{lng:null},{bus:"other"}])
    assert.throws(()=>record(trip(),{at:50000,bus:"b",lat:0,lng:0,accuracy:10,...patch},"driver",50000));
  assert.throws(()=>push(trip(),50000,0,"parent"));
});
test("stop and sibling visibility follows each passenger, even across trips",()=>{
  const t=trip();
  assert.deepEqual(parent(t).stops.map(s=>s.id),["A"]);
  t.students[1].guardian="p";
  t.students[0].state="released";
  assert.deepEqual(parent(t).stops.map(s=>s.id),["B"]);
  t.students[1].state="absent";
  assert.equal(parent(t),null);
  assert.ok(parent(trip()));
});
test("threshold crossings are deduplicated and arrival occurs once",()=>{
  const t=trip();
  const notes=[-0.035,-0.034,-0.015,-0.014,0,0].flatMap((lng,i)=>push(t,10000*i+10000,lng));
  const own=notes.filter(n=>n.phones.includes("p"));
  assert.deepEqual(own.map(e=>e.type),["approaching","approaching","arrived"]);
  assert.ok(own[0].minutes>5&&own[0].minutes<=10&&own[1].minutes<=5);
  const other=trip();
  interact(other,{action:"preferences",levels:[0]},{phone:"p",role:"parent"},0);
  assert.ok(!push(other,5000,-0.006).some(a=>a.phones.includes("p")));
  assert.ok(push(other,10000,0).some(a=>a.phones.includes("p")));
});
test("route controls detect deviations and reject stop injection and unauthorized approvals",()=>{
  const t=trip();
  push(t,10000,-0.04);
  const notes=record(t,{at:20000,bus:"b",lat:0.02,lng:-0.02,accuracy:10},"driver",20000);
  assert.ok(notes.some(n=>n.type==="route_deviation"));
  const action={action:"approveRoute",order:["B","A"]};
  assert.throws(()=>interact(t,action,{role:"parent"},20000));
  assert.throws(()=>interact(t,{...action,order:["B","X"]},{role:"coordinator"},20000));
  interact(t,action,{role:"coordinator"},20000);
  assert.equal(t.route[0].id,"B");
  assert.throws(()=>snapshotRoute(t.students,[{id:"1",stop:"A"}],t.route,"X"));
});
test("messages stay within a child's thread, quick replies have both languages",()=>{
  const t=trip();
  interact(t,{action:"message",student:"1",phrase:"ready"},{phone:"p",role:"parent"},50000);
  assert.equal(parent(t).messages[0].sw,"Tumefika kituoni.");
  assert.equal(live(t,"parent","q",50000).messages.length,0);
  assert.equal(live(t,"driver","d",50000).canMessage,false);
  push(t,51000,-0.04,"driver",6);
  assert.throws(()=>interact(t,{action:"message",student:"1",phrase:"ready"},{phone:"d",role:"driver"},51000));
});
test("weekly absence removes only matching trips and cannot erase boarding",()=>{
  const t=trip();
  const a=absence({from:"2027-02-01",until:"2027-02-24",period:"morning",weekly:true},t.students[0],"p","2027-02-01");
  assert.ok(matches(a,"2027-02-08","morning"));
  assert.ok(!matches(a,"2027-02-09","morning"));
  assert.ok(!matches(a,"2027-02-08","afternoon"));
  t.date="2027-02-08";t.period="morning";
  t.students[0].state="aboard";assert.throws(()=>apply(t,a));
  t.students[0].state="expected";assert.ok(apply(t,a));
  assert.equal(parent(t),null);
});
test("crew can switch only to the approved remaining stops, once",()=>{
  const t=trip(), order=["B","A"], crew={role:"attendant"}, request={action:"useAlternative",order};
  assert.throws(()=>interact(t,{action:"saveAlternative",order},crew,1));
  interact(t,{action:"saveAlternative",order},{role:"owner"},2);
  assert.equal(t.route[0].id,"A");
  assert.throws(()=>interact(t,{...request,order:["A","B"]},crew,3));
  assert.throws(()=>interact(t,request,{role:"driver"},4));
  assert.equal(interact(t,request,crew,5)[0].phones[0],"c");
  assert.equal(t.route[0].id,"B");
  assert.throws(()=>interact(t,request,crew,6));
});
test("drivers cannot read crew messages in motion or on stale GPS",()=>{
  const t=trip();
  push(t,10000,-0.1,"driver",0);
  interact(t,{action:"message",phrase:"ready"},{role:"driver"},11000);
  assert.equal(live(t,"driver","d",11000).messages.length,1);
  assert.equal(live(t,"driver","d",60000).messages.length,0);
  push(t,70000,-0.09,"driver",5);
  assert.equal(live(t,"driver","d",71000).messages.length,0);
});
