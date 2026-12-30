// Only the server chooses a delivery service and recipient.
function sender(env,request=fetch){
  const mode=env.REPORT_MAIL_MODE||"webhook";
  const resend=mode==="resend";
  if(!resend&&mode!=="webhook")return null;
  const token=env.REPORT_MAIL_TOKEN;
  const url=resend?"https://api.resend.com/emails":env.REPORT_MAIL_URL;
  if(!token||!url||!url.startsWith("https://"))return null;
  if(resend&&!/^[^\s@<>]+@[^\s@<>]+\.[^\s@<>]+$/.test(env.REPORT_FROM||""))return null;
  return async packet=>{
    const body=resend?{from:env.REPORT_FROM,to:[packet.to],subject:packet.subject,text:packet.text}:packet;
    const response=await request(url,{method:"POST",redirect:"error",signal:AbortSignal.timeout(10000),
      headers:{"Content-Type":"application/json",Authorization:"Bearer "+token,"Idempotency-Key":packet.id},
      body:JSON.stringify(body)});
    if(!response.ok)throw Error("Mail service rejected request");
    if(resend){
      const result=await response.json();
      if(!result?.id||result.error)throw Error("Missing email acknowledgement");
      return result.id;
    }
  };
}
module.exports={sender};
