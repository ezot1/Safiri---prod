const test = require("node:test");
const assert = require("node:assert/strict");
const http = require("node:http");
const {once} = require("node:events");
const {record, live} = require("../src/live-trip");
const {enqueue} = require("../src/school-trips");
const {deliverTrip} = require("../src/trip-delivery");
const {dispatchParentChannelBridge} = require("../src/notification-bridge");
const {rosterKey} = require("../src/fleet-policy");

// Only loopback is allowed, even if the host has live SMS credentials.
const guardian = "254700000000";
function scenario(env) {
  const trip = {id:"trip",bus:"bus",state:"active",alerts:[],
    students:[{id:"rider",name:"Private Rider",guardian,stop:"A",state:"expected"}],
    route:[{id:"A",name:"Private Stop",lat:-1.285,lng:36.95}]};
  const profile = {name:"Private School",administrator:"Manager"};
  const data = {
    "schools/demo":profile,
    "school_verifications/demo":{...profile,status:"approved"},
    "schools/demo/trips/trip":trip,
    ["school_roster/"+rosterKey("demo",guardian,"parent")]:{active:true,uid:"test",device:"test"}
  };
  const doc = key => ({get:async()=>({data:()=>data[key]}),
    collection:name=>({doc:id=>doc(key+"/"+name+"/"+id)})});
  const pending=[];
  const db={doc,collection:name=>({doc:id=>({name,id})})};
  const tx={create(ref,row){assert.equal(ref.name,"trip_notifications"); pending.push(row);}};
  function position(at,delta,source="driver",accuracy=10,measuredAt=at) {
    const events=record(trip,{bus:trip.bus,at:measuredAt,speed:6.5,lat:-1.285,lng:36.95-delta,accuracy},source,at);
    enqueue(tx,db,"demo",trip,events);
  }
  async function deliver(row,now=row.at) {
    const ref={get:async()=>({data:()=>row}),update:async patch=>Object.assign(row,patch)};
    await deliverTrip(db,{send:async()=>"test"},ref,now,options=>
      dispatchParentChannelBridge({...options,env,logger:{},fetchImpl:(url,config)=>{
        assert.equal(new URL(url).hostname,"127.0.0.1");
        return options.fetchImpl(url,{...config,redirect:"error"});
      }}));
  }
  return {trip,pending,position,deliver,view:now=>live(trip,"parent",guardian,now)};
}

async function receiver(t,status=202) {
  const requests=[];
  const server=http.createServer(async(req,res)=>{
    let raw="";
    for await(const chunk of req)raw+=chunk;
    requests.push({method:req.method,auth:req.headers.authorization,payload:JSON.parse(raw)});
    res.writeHead(status).end();
  });
  server.listen(0,"127.0.0.1");
  await once(server,"listening");
  t.after(()=>new Promise(resolve=>server.close(resolve)));
  return {requests,env:{SMS_WEBHOOK_URL:"http://127.0.0.1:"+server.address().port,SMS_WEBHOOK_TOKEN:"test-only"}};
}

test("simulated journey sends 10 min, 5 min and arrival exactly once to a local SMS receiver",async t=>{
  const {requests,env}=await receiver(t);
  const {position,deliver,pending}=scenario(env);
  for(const [at,delta] of [[10000,.04],[110000,.034],[120000,.033],[410000,.017],[420000,.016],[690000,0],[700000,0]]) {
    position(at,delta);
    for(const row of pending.filter(r=>!r.completed)) {
      await deliver(row);
      await deliver(row);
      assert.equal(row.failed,0);
    }
  }
  assert.deepEqual(pending.map(r=>r.minutes),[10,5,0]);
  assert.equal(requests.length,3);
  for(const [i,{method,auth,payload}] of requests.entries()) {
    assert.equal(method,"POST");
    assert.equal(auth,"Bearer test-only");
    assert.equal(payload.to,"+"+guardian);
    assert.equal(payload.transport,"SMS");
    assert.equal(payload.metadata.eventId,pending[i].id);
    assert.doesNotMatch(JSON.stringify(payload),/Private|36\.95|1\.285/);
    assert.match(payload.body,[/10 min.*dakika 10/,/5 min.*dakika 5/,/at your stop.*Basi limefika/][i]);
  }
});

test("backup takes over, stale estimates pause and delayed or post-exit SMS is suppressed",async t=>{
  const {requests,env}=await receiver(t);
  const {trip,position,view,pending,deliver}=scenario(env);
  position(10000,.034);
  position(30000,.033,"attendant");
  assert.equal(view(55000).fix.source,"driver");
  assert.equal(view(55001).fix.source,"attendant");
  assert.equal(view(75001).stops[0].minutes,null);
  await deliver(pending[0],75001);
  position(90000,.017);
  assert.equal(view(90000).fresh,true);
  assert.equal(pending.length,2);
  trip.students[0].state="released";
  assert.equal(view(90001),null);
  await deliver(pending[1],90001);
  assert.equal(requests.length,0);
});

test("missing provider and HTTP rejection record SMS failure even when push succeeds",async t=>{
  const {requests,env}=await receiver(t,503);
  for(const config of [{},env]){
    const {position,pending,deliver}=scenario(config);
    position(10000,.034);
    await deliver(pending[0]);
    assert.equal(pending[0].failed,1);
  }
  assert.equal(requests.length,1);
});

test("an ETA queued from a delayed GPS fix expires with the reading",async t=>{
  const {requests,env}=await receiver(t);
  const {position,pending,deliver}=scenario(env);
  position(40000,.034,"driver",10,10000);
  assert.equal(pending.length,1);
  await deliver(pending[0],55001);
  assert.equal(requests.length,0);
});

test("a replacement bus invalidates alerts from the previous vehicle",async t=>{
  const {requests,env}=await receiver(t);
  const {trip,position,pending,deliver}=scenario(env);
  position(10000,.034);
  trip.bus="replacement";
  await deliver(pending[0],11000);
  assert.equal(requests.length,0);
});
