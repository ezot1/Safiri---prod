const {chromium} = require('playwright-core');
const fs=require("node:fs"),assert=require("node:assert/strict");
(async()=>{
const browser=await chromium.launch({channel:'chrome'});
try{
const p=await browser.newPage({viewport:{width:1376,height:875}});
p.on('pageerror',err=>console.log(err));
const data={name:'Utawala Academy',today:'2027-01-05',buses:[{id:'b',plate:'KDB 120F',checked:'2026-01-01',capacity:30}],drivers:[{id:'d',name:'Test Driver',active:true,email:'test@example.org'}],attendants:[{id:'a',name:'Test Attendant'}],students:[{id:'x',name:'Sample student',admission:'X1'}],parents:[],trips:[{id:'trip',plate:'KDB 120F',driverName:'Test Driver',attendantName:'Test Attendant',delay:5,aboard:14,capacity:30}],incidents:[{id:'i',plate:'KDB 120F',detail:'Door needs inspection',state:'open',reported:'2027-01-05T06:00:00Z'}],reminders:[{name:'KDB 120F',label:'insurance',due:'2027-01-08'}],stops:[{name:'Gate A',lat:-1.2,lng:36.6},{name:'Gate B',lat:-1.28,lng:36.65}]};
data.trips[0].tracking={fresh:true,fix:{lat:-1.2,lng:36.61,at:Date.now(),source:"driver"},
  stops:[{name:"Gate A",id:"gate",lat:-1.2,lng:36.6,minutes:4}],suggestion:["gate"],messages:[]};
Object.assign(data,{plan:{status:'pilot',finance:true},invoices:[],entries:[],summary:{billed:1000,net:300,balance:700,overdue:0,unreconciled:0,discrepancies:0},
months:[{name:'2027-01',trips:1}],routes:[],history:[]});
data.stops[0].id="gate";
const shell=fs.readFileSync('index.html','utf8').replace(/<link rel="stylesheet".*?>/,'').replace(/<script .*?<\/script>/,'').replace('id="shell" hidden','id="shell"').replace('id="auth"','id="auth" hidden');
await p.setContent(shell);
await p.addStyleTag({path:'styles.css'});
await p.addScriptTag({content:fs.readFileSync('workspace.js','utf8').replace('export function','function')+
'\nconst sample='+JSON.stringify(data)+'; mount(async input=>{ if(input.action==="acknowledge")sample.incidents[0].state="acknowledged"; if(input.action==="preview")return {rows:[{line:2,record:input.rows[0],errors:["Duplicate in school or file"]}]};return sample},{columns:{buses:["plate","capacity"],drivers:["name","email","phone"],students:["admission","name","guardian"]}});'});
p.setDefaultTimeout(3000);
const click=name=>p.getByRole('button',{name,exact:true}).click();
await p.getByText('4 min',{exact:true}).waitFor();
await click('Acknowledge');
await p.getByText('Resolve',{exact:true}).waitFor();

for(const width of [1376,390]){
await p.setViewportSize({width,height:850});
for(const tab of ['Finance','Reports','Registry','Readiness','Incidents','Dispatch','Overview']){
await click(tab);
assert.equal(await p.locator('h1#title').textContent(),tab);
assert.equal(await p.evaluate(()=>document.body.scrollWidth<=innerWidth),true,tab+width);
if(tab==='Finance')await p.getByText('KES 700',{exact:true}).waitFor();
if(tab==='Reports'){await p.getByText('Monthly trends',{exact:true}).waitFor();assert.equal(await p.locator('input[name=from]').inputValue(),"2027-01-01");}
if(tab==='Dispatch'){
await p.getByLabel('Sample student · X1').check();
await p.getByLabel('Mapped stop').selectOption('gate');
await p.getByPlaceholder('Where and with whom will this child stay?').fill('Stay with attendant at school');
assert.equal(await p.locator('input[name=aboard]').count(),0);
}
if(tab==='Registry'){
await click('Drivers (1)');
await p.getByText("Link existing drivers").waitFor();
await click('Buses (1)');
await p.getByLabel('Plate',{exact:true}).fill("KDB 120F");
await p.getByLabel('Capacity',{exact:true}).fill("23");
await click('Preview record');
await p.getByText("Duplicate in school or file").waitFor();
assert.equal(await p.getByText("Save 1 record(s)").count(),0);
}
}
}
await p.evaluate(()=>{
  mount(async()=>({schools:[{id:"demo",name:"Pilot",status:"approved",students:10,buses:2,trips:5,revenue:0,
    subscription:{status:"pilot",finance:true}}],audit:[],checked:1,failures:0}),{platform:true});
});
await p.getByText("Platform oversight").waitFor();
await p.locator("select[name=school]").selectOption("demo");
for(const category of ["SMS","Maps","Hosting","Maintenance","Support"])await p.locator("input[name="+category+"]").fill("200");
await click("Calculate cost");
await p.getByText(/KES 100 per student/).waitFor();
console.log("OK: 7 panels, 2 sizes, incident acknowledgement, invalid import");
}finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
