const test=require("node:test");
const assert=require("node:assert/strict");
const {sender}=require("../src/sender");
test("Resend sends one plain-text summary with a stable key and records acceptance only",async()=>{
  const env={REPORT_MAIL_MODE:"resend",REPORT_FROM:"reports@example.org",REPORT_MAIL_TOKEN:"mock"};
  const packet={id:"school-period",to:"owner@example.org",subject:"Summary",text:"Totals"};
  const send=sender(env,async(url,opts)=>{
    assert.equal(url,"https://api.resend.com/emails");
    assert.equal(opts.headers["Idempotency-Key"],packet.id);
    assert.equal(opts.redirect,"error");
    assert.deepEqual(JSON.parse(opts.body),{from:env.REPORT_FROM,to:[packet.to],subject:"Summary",text:"Totals"});
    return Response.json({id:"accepted"});
  });
  assert.equal(await send(packet),"accepted");
  assert.equal(sender({...env,REPORT_MAIL_TOKEN:""}),null);
  await assert.rejects(sender(env,async()=>Response.json({error:"no"}))(packet));
  await assert.rejects(sender(env,async()=>new Response("",{status:429}))(packet));
});
const {classify,merchant}=require("../src/checkout");
test("match order, KES amount, tracking and receipt before credit",()=>{
  const order={id:"test",amount:4500,tracking:"T"};
  const data={order_tracking_id:"T",merchant_reference:"test",status_code:1,amount:4500,
    payment_method:"M-PESA",confirmation_code:"TEST0001",currency:"KES"};
  assert.equal(classify(order,data),"mpesa");
  assert.equal(classify(order,{...data,payment_method:"Visa"}),"card");
  assert.equal(classify(order,{...data,payment_method:"Bank Transfer"}),"bank");
  assert.equal(classify(order,{...data,payment_method:"unrecognised"}),"review");
  assert.equal(classify(order,{...data,status_code:3}),"review");
  for(const patch of [{currency:"USD"},{amount:1},{amount:[4500]},{order_tracking_id:"wrong"},{merchant_reference:"wrong"},
    {confirmation_code:null},{status_code:null}])assert.throws(()=>classify(order,{...data,...patch}));
  assert.equal(merchant({},"test"),null);
});
