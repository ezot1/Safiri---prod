const test = require("node:test");
const assert = require("node:assert/strict");
const {preview,blockers,day,checks,reminders,dateOK} = require("../src/fleet-policy");
const fleet = require("../src/fleet");
const today = "2027-01-01";
const bus = {id:"bus",plate:"KAB 100C",active:true,insurance:today,inspection:today,maintenance:today,
  checked:today,checks:Object.fromEntries(checks.map(key => [key,true]))};
const driver = {id:"driver",name:"Driver",phone:"254700000001",active:true,authorized:true,licence:today};
const attendant = {id:"attendant",phone:"254700000002",active:true,authorized:true};
const data = {buses:[bus],drivers:[driver],attendants:[attendant],incidents:[],trips:[]};
const trip = {bus:bus.id,driver:driver.id,attendant:attendant.id};

test("Nairobi midnight, expiry day and calendar validation",()=>{
  assert.equal(day(Date.parse("2026-12-31T21:00:00Z")),today);
  assert.equal(dateOK("2027-02-29"),false);
  assert.deepEqual(blockers(data,trip,today),[]);
  assert.equal(reminders(data,today).length,4);
  assert.equal(blockers(data,trip,"2027-01-02").length,5);
});
test("conflicts, failed checks, unresolved incidents and revoked phone roles block dispatch",()=>{
  const bad = {...data,drivers:[{...driver,authorized:false}],buses:[{...bus,checks:{...bus.checks,brakes:false}}],
    incidents:[{bus:bus.id,state:"open"}],trips:[{...trip,state:"active",driverPhone:attendant.phone}]};
  assert.equal(blockers(bad,trip,today).length,5);
});
test("preview detects duplicate plates, invalid seats and duplicate contacts",()=>{
  const result = preview("buses",[{plate:"kab100c",capacity:"3"},{plate:"ABC",capacity:130},{plate:"A BC",capacity:20}],data);
  assert.ok(result.every(row => row.errors.length));
  const list = preview("drivers",[{name:"Example",phone:"0700 000 001",email:"test@example.org"}],data);
  assert.equal(list[0].errors.length,1);
});
test("require a school guardian and ignore extra imported fields",()=>{
  const row = {admission:"A1",name:"Test",guardian:"0700000002",admin:true};
  assert.equal(preview("students",[row],{students:[],parents:[]})[0].errors.length,1);
  const parsed = preview("students",[row],{students:[],parents:[attendant]})[0];
  assert.equal(parsed.errors.length,0);
  assert.equal(parsed.record.admin,undefined);
});
test("other school, revoked session and phone-only sessions denied before database access",async()=>{
  const run = fleet({}, {auth:{getUser:async()=>({email:"a@example.org",emailVerified:true,tokensValidAfterTime:today})}, HttpsError:Error});
  const token = {email:"a@example.org",email_verified:true,auth_time:1};
  const auth = {uid:"a",token};
  await assert.rejects(run({auth,data:{schoolId:"b"}}),/permission-denied/);
  await assert.rejects(run({auth,data:{schoolId:"a"}}),/permission-denied/);
  await assert.rejects(run({auth:{...auth,token:{...token,firebase:{sign_in_provider:"phone"}}},data:{schoolId:"a"}}),/permission-denied/);
});
