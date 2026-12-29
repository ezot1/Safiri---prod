const test=require("node:test");
const assert=require("node:assert/strict");
const {applyEvent,manifest,canFinish}=require("../src/trip-policy");
const {allowed,view}=require("../src/school-trips");
const trip=()=>({plate:"Bus A",driverPhone:"driver",attendantPhone:"attendant",
  coordinator:"coordinator",headteacher:"headteacher",students:["a","b"].map(id=>({
    id,state:"aboard",version:0,guardian:id,guardianName:id,plan:"Private plan"}))});
const act=(t,role,action,info={})=>applyEvent(t,{action,student:"a",version:t.students[0].version,...info},
  {role,phone:role==="parent"?"a":role,uid:role},1000);

test("parents cannot inspect another family, nominate for it, or approve their own substitute",()=>{
  const t=trip();
  assert.equal(allowed(t,"parent","outsider"),false);
  assert.equal(view(t,"parent","a",0).students.length,1);
  assert.throws(()=>act(t,"parent","nominate",{name:"Guest",student:"b"}));
  act(t,"parent","nominate",{name:"Guest"});
  assert.throws(()=>act(t,"parent","verify"));
  assert.throws(()=>act(t,"attendant","release",{to:"substitute"}));
  act(t,"owner","verify");
  act(t,"attendant","release",{to:"substitute"});
  assert.equal(t.students[0].collectedBy,"Guest");
  assert.equal(t.aboard,1);
});
test("handover timeout is five minutes and does not release a child",()=>{
  const t=trip();
  const [alert]=act(t,"attendant","waiting");
  assert.deepEqual(alert.phones,["a","coordinator"]);
  assert.equal(t.students[0].waitUntil,301000);
  assert.equal(t.aboard,2);
  assert.throws(()=>act(t,"attendant","waiting"));
});
test("end check requires physical check, guardian confirmation and separate attendant closure",()=>{
  const t=trip();
  const alerts=act(t,"attendant","endCheck");
  assert.deepEqual(alerts[0].phones,["a","driver"]);
  assert.throws(()=>act(t,"parent","safe"));
  const [missing]=act(t,"attendant","missing");
  assert.deepEqual(missing.phones,["coordinator","headteacher","a","driver"]);
  assert.throws(()=>act(t,"attendant","release",{to:"guardian"}));
  act(t,"parent","safe");
  assert.throws(()=>act(t,"owner","close"));
  act(t,"attendant","close");
  assert.equal(canFinish(t),false);
  assert.equal(t.aboard,1);
});
test("no bus change until every rider has transferred",()=>{
  const t=trip();
  act(t,"driver","sos",{category:"breakdown",lat:-1,lng:36});
  assert.equal(t.sos.location.lat,-1);
  t.replacement={bus:"bus2",plate:"Bus B",capacity:10};
  act(t,"attendant","transfer");
  assert.equal(t.plate,"Bus A");
  assert.throws(()=>act(t,"attendant","transfer"));
  assert.throws(()=>act(t,"owner","resolveSOS",{detail:"Ready"}));
  act(t,"attendant","transfer",{student:"b",version:0});
  assert.equal(t.plate,"Bus B");
  assert.equal(t.aboard,2);
  act(t,"owner","resolveSOS",{detail:"Checked both riders"});
  assert.equal(t.sos,undefined);
});
test("reject duplicate and over-capacity manifests, stale updates and unrecorded students",()=>{
  const row={id:"a",plan:"Return to school"};
  const build=(rows,capacity)=>manifest({passengers:rows},[{id:"a",guardian:"g"}],[{phone:"g"}],[],{capacity});
  assert.throws(()=>build([row,row],2));
  assert.throws(()=>build([row],0));
  const t=trip();
  t.students=build([row],1);
  assert.throws(()=>act(t,"attendant","endCheck"));
  assert.throws(()=>act(t,"attendant","board",{version:1}));
  act(t,"attendant","board");
  act(t,"attendant","release",{to:"guardian"});
  assert.equal(canFinish(t),true);
});
test("a guardian no longer sees SOS location after their child exits",()=>{
  const t=trip();
  act(t,"driver","sos",{category:"medical",lat:-1.1,lng:36.1});
  assert.equal(view(t,"parent","a",1000).sos.location.lng,36.1);
  act(t,"attendant","release",{to:"guardian"});
  assert.equal(view(t,"parent","a",2000).sos,null);
  assert.ok(view(t,"parent","b",2000).sos);
});
test("SMS and push target the exact active recipients without child details and skip completed notifications",async()=>{
  const {deliverTrip}=require("../src/trip-delivery");
  const {rosterKey}=require("../src/fleet-policy");
  const t=trip();
  t.students[0].name="Private Child";
  t.alerts=[{id:"notice"}];t.state="active";
  const row={id:"notice",type:"inspect_bus",schoolId:"school",tripId:"trip",at:10,phones:["driver","a"]};
  const rows={"schools/school":{name:"Private School",administrator:"Manager"},
    "school_verifications/school":{name:"Private School",administrator:"Manager",status:"approved"},
    "schools/school/trips/trip":t};
  for(const [phone,role] of [["a","parent"],["driver","driver"]]){
    rows["school_roster/"+rosterKey("school",phone,role)]={uid:phone,active:true,device:phone};
  }
  const doc=key=>({get:async()=>({data:()=>rows[key]}),collection:name=>({doc:id=>doc(key+"/"+name+"/"+id)})});
  const ref={get:async()=>({data:()=>row}),update:async patch=>Object.assign(row,patch)};
  const sms=[],push=[];
  const send=()=>deliverTrip({doc},{send:async m=>{push.push(m);}},ref,20,async m=>{
    sms.push(m);return {sms:{delivered:true}};
  });
  await send();await send();
  assert.deepEqual(sms.map(m=>m.phone).sort(),["a","driver"]);
  assert.deepEqual(push.map(m=>m.token).sort(),["a","driver"]);
  assert.ok(!JSON.stringify([sms,push]).includes("Private"));
  assert.equal(row.failed,0);
});
test("a queued no-collector event preserves its original wait without allowing automatic exit",()=>{
  const t=trip();
  const [message]=applyEvent(t,{action:"waiting",student:"a",version:0,capturedAt:1000},
    {uid:"test",role:"attendant",phone:"attendant"},310000);
  assert.equal(message.due,301000);
  assert.equal(t.aboard,2);
  assert.equal(canFinish(t),false);
});
