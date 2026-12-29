const {dateOK,day}=require("./fleet-policy");
const {SafetyError}=require("./trip-policy");

function matches(row,date,period){
  return row.from<=date && date<=row.until && (row.period==="both"||row.period===period) &&
    (!row.weekly || new Date(row.from).getUTCDay()===new Date(date).getUTCDay());
}
function absence(input,student,phone,today){
  const {from,until,period}=input;
  if(!student || student.guardian!==phone || !dateOK(from)||!dateOK(until)||
    from<today||from>until||Date.parse(until)-Date.parse(today)>366*86400000||
    !["morning","afternoon","both"].includes(period))throw new SafetyError("Check student, trip and dates within the coming year.");
  return {student:student.id,name:student.name,guardian:phone,from,until,period,weekly:input.weekly===true,acknowledged:false};
}
function apply(t,row){
  if(!matches(row,t.date,t.period))return false;
  const s=t.students.find(r=>r.id===row.student&&r.guardian===row.guardian);
  if(!s)return false;
  if(s.state==="aboard")throw new SafetyError("The child is already aboard. Contact the school.");
  if(s.state!=="expected")return false;
  s.state="absent";s.version++;s.absence=true;
  return true;
}
module.exports={matches,absence,apply,day};
