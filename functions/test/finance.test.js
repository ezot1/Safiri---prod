const test=require("node:test");
const assert=require("node:assert/strict");
const {subscription,report,money,DAY}=require("../src/finance");
const {aggregate}=require("../src/reports");
test("trial, paid term, zero grace and default grace use exclusive boundaries",()=>{
  const trial={started:0};
  assert.equal(subscription(trial,30*DAY-1).status,"trial");
  assert.equal(subscription(trial,30*DAY).status,"grace");
  assert.equal(subscription(trial,44*DAY).restricted,true);
  assert.equal(subscription({...trial,grace:0},30*DAY).restricted,true);
  assert.equal(subscription({...trial,paidUntil:80*DAY},44*DAY).status,"active");
  assert.equal(subscription({...trial,suspended:true},DAY).restricted,true);
  assert.equal(subscription(null,DAY).restricted,false);
});
test("ledger flags orphaned receipts and discrepancies per bill even if totals cancel",()=>{
  const bills=[{id:"a",paid:250,total:500,due:"2026-01-02"},{id:"b",paid:250,total:500,due:"2027-01-01"}];
  const entries=[{invoice:"a",amount:500},{invoice:"x",amount:1}];
  const summary=report(bills,entries,"2026-01-03");
  assert.equal(summary.discrepancies,3);
  assert.equal(summary.overdue,250);
  for(const n of [NaN,0,-10,0.1,"100",Infinity,1e10])assert.equal(money(n),false);
});
test("period reports count refunds, fuel, absent students and incidents without names or messages",()=>{
  const date="2027-01-20";
  const r=aggregate([{date,driverName:"Driver",plate:"Bus",state:"finished",students:[{name:"Secret",state:"absent"}],
    delay:3,incidentCount:2,chat:[{role:"parent",en:"Secret"}]}],
    [{date,amount:-100},{date:"2027-02-01",amount:500}],[],[{date,amount:700,kind:"fuel"}],date,date);
  assert.deepEqual([r.months[0].fees,r.months[0].refunds,r.months[0].fuel,r.months[0].incidents,r.months[0].absent],[0,100,700,2,1]);
  assert.ok(!JSON.stringify(r).includes("Secret"));
});
test("only the current verified owner gets weekly or monthly summaries",()=>{
  const {period,permitted}=require("../src/report-mail");
  const time=Date.parse("2027-02-01T04:00:00Z");
  assert.deepEqual(period(time,"weekly"),{from:"2027-01-25",until:"2027-01-31"});
  assert.deepEqual(period(time,"monthly"),{from:"2027-01-01",until:"2027-01-31"});
  assert.equal(period(time+DAY,"weekly"),null);
  const user={uid:"first",email:"a@example.org",emailVerified:true};
  const profile={name:"School",ownerUid:"first",administrator:"Admin"};
  const review={...profile,status:"approved"};
  const ok=patch=>permitted({...user,...patch},{email:user.email},review,profile);
  assert.ok(ok({}));
  for(const patch of [{uid:"other"},{disabled:true},{emailVerified:false},{email:"b@example.org"}])assert.equal(ok(patch),false);
});
