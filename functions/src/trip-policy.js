const { clean } = require("./fleet-policy");

class SafetyError extends Error {}
const requireState = (ok, message) => { if (!ok) throw new SafetyError(message); };
const count = t => t.students.filter(s => s.state === "aboard").length;
const openCheck = s => s.check && s.check !== "closed";
const staff = ["coordinator","headteacher"];
const emergency = ["accident","medical","security","breakdown","other"];
const canFinish = t => !!t.students?.length && !t.sos && !t.replacement &&
  t.students.every(s => ["released","absent","confirmed"].includes(s.state) && !openCheck(s));

function manifest(input, students, parents, trips, bus) {
  const roster = input.passengers;
  requireState(Array.isArray(roster) && roster.length && roster.length <= bus.capacity,
    "Select students within seat capacity.");
  const seen = new Set(trips.flatMap(t => t.students?.map(s => s.id) || []));
  return roster.map(row => {
    const student = students.find(s => s.id === row?.id);
    const guardian = parents.find(p => p.phone === student?.guardian);
    requireState(student && guardian && !seen.has(student.id), "Student unavailable, duplicated or on another trip.");
    seen.add(student.id);
    const plan = clean(row.plan, 300);
    requireState(plan, "Enter a fallback plan for each student.");
    return {id:student.id,name:student.name,guardian:guardian.phone,guardianName:guardian.name,
      plan,state:"expected",version:0};
  });
}

function applyEvent(t, input, actor, now) {
  const {action} = input;
  const {role,phone,uid} = actor;
  const s = t.students.find(row => row.id === input.student);
  const messages = [];
  const notify = (type, phones, student=null) => {
    messages.push({type,phones:[...new Set(phones)],student,at:now});
  };
  const admins = [t.coordinator,t.headteacher];
  const crew = [t.driverPhone,t.attendantPhone];
  const families = t.students.filter(x=>!["absent","released","confirmed"].includes(x.state)).map(x=>x.guardian);
  const attendant = role==="attendant" && phone===t.attendantPhone;
  const parent = role==="parent" && s && phone===s.guardian;
  const official = role==="owner" || (staff.includes(role) && phone===t[role]);
  const check = requireState;
  const need = ok => check(ok,"This action is not available to your account.");
  const requireChild = () => check(s && s.version === input.version, "Attendance changed. Refresh and check this child.");
  const onBoard = () => check(s.state==="aboard" && !openCheck(s), "Check the current boarding or safety status.");
  let childChanged = false;
  switch(action) {
    case "board":
    case "absent":
      need(attendant); requireChild();
      check(s.state==="expected" && !t.ending && !t.sos && !t.replacement, "Boarding unavailable.");
      s.state=action==="board"?"aboard":"absent";
      childChanged=true;
      break;
    case "nominate": {
      need(parent); requireChild();
      check(["expected","aboard"].includes(s.state) && !openCheck(s),"Handover already closed.");
      const name=clean(input.name);
      check(name,"Enter the substitute's name.");
      s.substitute={name,requestedBy:uid,verified:false};
      childChanged=true;
      break;
    }
    case "verify":
      need(official); requireChild();
      check(s.substitute && !s.substitute.verified && ["expected","aboard"].includes(s.state) &&
        !openCheck(s) && s.substitute.requestedBy!==uid, "Check the pending nomination.");
      s.substitute.verified=true;
      s.substitute.verifiedBy=uid;
      childChanged=true;
      break;
    case "release":
      need(attendant); requireChild(); onBoard();
      check(!t.replacement && (input.to==="guardian" ||
        (input.to==="substitute" && s.substitute?.verified === true)), "Verify the collector before handover.");
      s.state="released";
      s.collectedBy=input.to==="guardian"?s.guardianName:s.substitute.name;
      delete s.waitUntil;
      childChanged=true;
      break;
    case "waiting":
      need(attendant); requireChild(); onBoard();
      check(!s.waitUntil,"Waiting period already started.");
      // Delayed uploads may shorten the prompt timer but never release a child.
      const started=Number.isSafeInteger(input.capturedAt) && input.capturedAt>now-86400000 ?
        Math.min(now,input.capturedAt):now;
      s.waitUntil=started+300000;
      notify("no_collector",[s.guardian,t.coordinator],s.id);
      messages[messages.length-1].due=s.waitUntil;
      childChanged=true;
      break;
    case "endCheck":
      need(attendant);
      check(!t.ending && !t.replacement && !t.sos,"End check already started or transfer incomplete.");
      check(t.students.every(row=>row.state!=="expected"),"Record boarding or absence for every child.");
      t.ending=true;
      for (const row of t.students.filter(r=>r.state==="aboard")) {
        row.check="inspect";
        row.version++;
        notify("inspect_bus",[row.guardian,t.driverPhone],row.id);
      }
      break;
    case "found":
    case "missing":
      need(attendant); requireChild();
      check(s.check==="inspect","Record a physical check once.");
      s.checkedAt=now;
      s.checkedBy=uid;
      s.check=action;
      if(action==="missing") notify("missing_child",[...admins,s.guardian,t.driverPhone],s.id);
      childChanged=true;
      break;
    case "safe":
      need(parent); requireChild();
      check(["missing","found"].includes(s.check),"An attendant must check the bus first.");
      s.confirmedAt=now;
      s.confirmedBy=uid;
      s.check="safe";
      childChanged=true;
      break;
    case "close":
      need(attendant); requireChild();
      check(s.check==="safe" && s.confirmedBy && s.confirmedBy!==uid && s.checkedBy,
        "An authorised guardian must confirm safety in Safiri first.");
      s.check="closed";
      s.closedBy=uid;
      s.closedAt=now;
      s.state="confirmed";
      delete s.waitUntil;
      notify("resolved",[s.guardian,t.driverPhone,...admins],s.id);
      childChanged=true;
      break;
    case "sos": {
      need(attendant || (role==="driver" && phone===t.driverPhone));
      check(!t.sos && emergency.includes(input.category) && !(t.ending && input.category==="breakdown"),"Select a category or review the open SOS.");
      const {lat,lng}=input;
      const located=Number.isFinite(lat)&&Math.abs(lat)<=90 && Number.isFinite(lng)&&Math.abs(lng)<=180;
      t.incidentCount=(t.incidentCount||0)+1;
      t.sos={category:input.category,at:now,by:uid,location:located?{lat,lng}:null};
      notify("sos",[...admins,...crew,...families]);
      break;
    }
    case "resolveSOS":
      need(official);
      check(t.sos && !t.replacement && clean(input.detail,300),"Record the response and finish any transfer first.");
      check(t.sos.category!=="breakdown" || t.sos.transferredAt, "Confirm every transfer first.");
      delete t.sos;
      break;
    case "transfer":
      need(attendant); requireChild(); onBoard();
      check(t.replacement && !s.transferred,"No pending transfer for this child.");
      s.transferred=true;
      childChanged=true;
      if(t.students.every(row=>row.state!=="aboard" || row.transferred)){
        Object.assign(t,t.replacement,{fixes:{},pace:null,anchor:null,offRoute:false,lastDeviation:null});
        delete t.replacement;
        t.sos.transferredAt=now;
        for(const row of t.students) delete row.transferred;
        notify("replacement_confirmed",[...families,...admins,t.driverPhone]);
      }
      break;
    default: throw new SafetyError("Unknown safety action.");
  }
  if(childChanged)s.version++;
  t.aboard=count(t);
  return messages;
}
module.exports={SafetyError,manifest,canFinish,applyEvent,staff,openCheck};
