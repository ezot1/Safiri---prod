const {clean}=require("./fleet-policy");
const {identifier}=require("./finance");
const roles=["parent","driver","attendant","coordinator","headteacher","administrator"];
const gates={
  1:[...roles.map(role=>"Android "+role),...roles.map(role=>"iOS "+role),"Web school access","Web platform access","Android signing and auth","iOS signing and auth","School isolation"],
  2:["Roster and dispatch","Fleet compliance","Concurrent load"],
  3:["Offline restart and sync","Missing collector","Emergency escalation","Breakdown and transfer","Guardian confirmation","No network emergency drill"],
  4:["GPS field accuracy","Device and battery fallback","Sibling privacy","SMS receipt","SMS-only family policy"],
  5:["Payment reconciliation","Bank and accounting review","Email recipient isolation","Pricing and retention approval"],
  6:["Security review","Recovery drill","Rollback drill","Structured feedback","Measurement window approval"]
};
function status(build){
  const phases=Object.entries(gates).map(([phase,required])=>{
    const checks=required.map(name=>({name,...(build.checks[name]||{result:"pending"})}));
    const ready=checks.every(c=>c.result==="pass"&&!c.defect);
    return {phase,checks,ready,signed:ready?build.signed[phase]||null:null};
  });
  return {id:build.id,phases,complete:phases.every(p=>!!p.signed),revision:build.revision};
}
async function release({db,actor,input,now,check}){
  const {action,build,phase,revision}=input;
  check(identifier(build)&&build.length>=7,"Enter the candidate commit or build ID.");
  const ref=db.collection("release_candidates").doc(build);
  return db.runTransaction(async tx=>{
    const record=(await tx.get(ref)).data()||{id:build,checks:{},signed:{},revision:0};
    if(action==="candidate")return status(record);
    check(Number.isInteger(phase)&&gates[phase]&&record.revision===revision,"Refresh this candidate before editing.");
    const entry={actor,at:now,action,phase};
    if(action==="evidence"){
      const {gate,result}=input;
      const device=clean(input.device,120),proof=clean(input.proof,300),defect=clean(input.defect,200);
      check(gates[phase].includes(gate)&&["pass","fail","blocked"].includes(result)&&device&&proof&&
        (result==="pass"?!String(input.defect||"").trim():!!defect),"Provide the device, evidence and any open defect.");
      Object.assign(entry,{gate,result,device,proof,defect});
      record.checks[gate]=entry;
      for(let i=phase;i<=6;i++)delete record.signed[i];
    }else{
      const stages=status(record).phases;
      check(action==="signPhase"&&stages[phase-1].ready&&!record.signed[phase]&&
        stages.slice(0,phase-1).every(p=>p.signed),"Resolve all required checks and earlier phases before sign-off.");
      record.signed[phase]=entry;
    }
    record.revision++;
    tx.set(ref,record);
    tx.create(ref.collection("history").doc(String(record.revision)),entry);
    return status(record);
  });
}
module.exports={release,status,gates};
