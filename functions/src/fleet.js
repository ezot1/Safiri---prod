const tracking=require("./live-trip");
const travel=require("./travel-absence");
const { kinds, checks, clean, day, dateOK, rosterKey, preview, reminders, blockers } = require("./fleet-policy");
const { manifest, applyEvent, SafetyError, canFinish } = require("./trip-policy");
const { enqueue,activeAlerts } = require("./school-trips");
const { randomUUID } = require("node:crypto");
const { normalizeKenyanPhone } = require("./payment-utils");

module.exports = (db, { auth, stamp, HttpsError, now = Date.now }) => async request => {
  const {uid, token} = request.auth || {};
  const fail = (code, message) => { throw new HttpsError(code, message); };
  const deny = () => fail("permission-denied", "Use the verified school administrator account.");
  const check = (ok, msg) => { if (!ok) fail("failed-precondition", msg); };
  if (!uid || !/^[A-Za-z0-9_-]{1,128}$/.test(uid) || token?.email_verified !== true ||
      !token.email || token.firebase?.sign_in_provider === "phone") deny();
  const user = await auth.getUser(uid);
  if (user.disabled || !user.emailVerified || user.email !== token.email ||
      !Number.isFinite(token.auth_time) || token.auth_time * 1000 < Date.parse(user.tokensValidAfterTime)) deny();
  const input = request.data || {};
  if (input.schoolId !== uid) deny();
  const {action, kind} = input;
  if(["platform","configurePlan","renewPlan","candidate","evidence","signPhase","pilotSummary"].includes(action))
    return require("./platform").platform({db,request,input,check,deny,now:now(),stamp});
  const school = db.doc("schools/" + uid);
  const collection = name => school.collection(name);
  const access = (role, phone) => db.doc("school_roster/" + rosterKey(uid, phone, role));
  const today = day(now());
  return db.runTransaction(async tx => {
    const profile = (await tx.get(school)).data();
    const review = (await tx.get(db.doc("school_verifications/" + uid))).data();
    if (profile?.ownerUid !== uid || review?.status !== "approved" ||
      profile.name !== review.name || profile.administrator !== review.administrator) deny();

    // A shared revision serializes roster imports and simultaneous dispatches
    // even when both queries initially return zero records.
    const guard = collection("operations").doc("revision");
    const revision = (await tx.get(guard)).data()?.number || 0;
    const audit = (target, extra = {}) => {
      tx.set(guard, { number:revision+1 });
      tx.create(db.collection("school_audit").doc(), {uid, actor:uid, action, target, at:stamp(), ...extra});
    };
    const read = async name => {
      let query = collection(name);
      if (name === "trips") query = query.where("state", "==", "active");
      if (name === "incidents") query = query.where("state", "in", ["open","acknowledged"]);
      const snap = await tx.get(query.limit(2001));
      check(snap.size <= 2000, "Collection exceeds the pilot limit. Contact support.");
      return snap.docs.map(doc => {
        const {createdAt,updatedAt,...fields} = doc.data();
        return {...fields,id:doc.id};
      });
    };
    if(["pilot","pilotWindow","pilotCalls","pilotSms","pilotFeedback"].includes(action))
      return require("./pilot").pilot({tx,school,input,read,check,audit,today,uid});
    const billing=require("./finance");
    const account=db.doc("school_plans/"+uid);
    const plan=billing.subscription((await tx.get(account)).data(),now());
    if(action==="scheduleReport"){
      check(["off","weekly","monthly"].includes(input.frequency),"Select a frequency.");
      check(input.frequency==="off"||(!plan.restricted&&(!review.email||review.email===user.email)),"Recheck the verified school email.");
      const ref=db.doc("report_schedules/"+uid);
      if(input.frequency==="off")tx.delete(ref);
      else tx.set(ref,{email:user.email,frequency:input.frequency},{merge:true});
      audit(uid);
      return {};
    }
    if(action==="requestRenewal"){
      check(plan.end&&[30,90,120,365].includes(input.days),"Select a renewal duration.");
      tx.update(account,{renewal:input.days});
      audit(uid);
      return {};
    }
    if(plan.restricted && ["import","linkDriver","dispatch","issueFee"].includes(action))
      check(false,"Contact Safiri to renew. Active trips and safety tools remain available.");
    if(["finance","issueFee","payFee","refundFee","remindFee","reconcile"].includes(action)){
      check(plan.finance,"Finance is disabled for this school.");
      return billing.finance({input,tx,collection,read,check,audit,now:now(),today,plan,uid});
    }
    if(["reports","addCost"].includes(action)){
      if(action==="addCost")check(plan.finance&&!plan.restricted,"Cost entry unavailable.");
      const result=await require("./reports").schoolReports({tx,collection,check,read,input,today,audit,plan});
      if(action==="reports")result.frequency=(await tx.get(db.doc("report_schedules/"+uid))).get("frequency")||"off";
      return result;
    }
    const roster = async row => (await tx.get(access(kind.slice(0,-1), row.phone))).data();
    if (action === "preview" || action === "import") {
      check(kinds.includes(kind) && Array.isArray(input.rows) && input.rows.length > 0 &&
        input.rows.length <= 100, "Choose 1 to 100 rows.");
      const data = { [kind]:await read(kind) };
      if (kind === "students") data.parents = await read("parents");
      const rows = preview(kind, input.rows, data);
      if (action === "preview") return {rows};
      check(rows.every(r => !r.errors.length), "Review errors or duplicates before saving.");
      check(data[kind].length + rows.length <= 2000, "Pilot limit reached.");
      const people = ["parents","drivers","attendants"].includes(kind);
      const prior = people ? await Promise.all(rows.map(r => roster(r.record))) : [];
      rows.forEach(({record},i) => {
        tx.create(collection(kind).doc(), {...record, createdAt:stamp(), updatedAt:stamp()});
        if (people && !prior[i]) {
          const role = kind.slice(0,-1);
          tx.create(access(role,record.phone), {schoolId:uid,phone:record.phone,active:true,role,at:stamp()});
        }
      });
      audit(kind,{ count:rows.length });
      return { count:rows.length };
    }

    const find = (list, key) => {
      const row = list.find(item => item.id === key);
      check(row, "Record unavailable. Refresh the dashboard.");
      return row;
    };
    if (action === "linkDriver") {
      // Only migrate a legacy record. Number changes and recycled accounts
      // require a separate verified recovery process.
      const drivers = await read("drivers");
      const driver = find(drivers, input.id);
      const phone = normalizeKenyanPhone(input.phone);
      check(driver.active === true && !driver.phone && phone, "Select an active driver without a number and enter a valid mobile.");
      check(!drivers.some(d => normalizeKenyanPhone(d.phone) === phone), "Phone already linked to another driver.");
      const ref = access("driver", phone);
      const existing = (await tx.get(ref)).data();
      check(!existing || (existing.active === true && existing.schoolId === uid && existing.phone === phone &&
        existing.role === "driver"), "Check the existing driver role first.");
      if (!existing) tx.create(ref, {schoolId:uid,phone,active:true,role:"driver",at:stamp()});
      tx.update(collection("drivers").doc(driver.id), {phone,updatedAt:stamp()});
      audit(driver.id);
      return {};
    }
    if (action === "document" || action === "download") {
      const label = input.label;
      check(["licence","inspection","insurance"].includes(label), "Unknown document type.");
      const group = label === "licence" ? "drivers" : "buses";
      const row = find(await read(group), input.id);
      const doc = collection(group).doc(row.id);
      const file = doc.collection("documents").doc(label);
      if (action === "download") {
        const stored = (await tx.get(file)).data();
        check(stored, "Document unavailable.");
        audit(row.id,{label});
        return {file:stored.file};
      }
      check(dateOK(input.expiry), "Enter an expiry date.");
      const image = input.file;
      check(typeof image === "string" && image.length <= 700000 &&
        /^data:image\/jpeg;base64,\/9j\/[a-zA-Z0-9+/]+={0,2}$/.test(image) &&
        image.length > 300, "Choose a JPEG up to 512 KB.");
      tx.set(file, {file:image, at:stamp()});
      tx.update(doc,{[label]:input.expiry,updatedAt:stamp()});
      audit(row.id,{label,expiry:input.expiry});
      return {};
    }
    if (action === "acknowledge" || action === "resolve") {
      const issue = find(await read("incidents"), input.id);
      const ack = action === "acknowledge";
      check(issue.state === (ack ? "open" : "acknowledged"), "Refresh incident status.");
      const resolution = clean(input.resolution,300);
      check(ack || resolution, "Record the resolution first.");
      tx.update(collection("incidents").doc(issue.id), {state:ack?"acknowledged":"resolved",
        resolution, updatedAt:stamp()});
      audit(issue.id);
      return {};
    }
    if (action === "check" || action === "service" || action === "report") {
      const bus = find(await read("buses"), input.bus);
      const ref = collection("buses").doc(bus.id);
      if (action === "check") {
        check(checks.every(key => typeof input.checks?.[key] === "boolean"), "Complete the checklist.");
        const results = Object.fromEntries(checks.map(key => [key,input.checks[key]]));
        tx.update(ref, {checked:today, checks:results, updatedAt:stamp()});
        audit(bus.id,{results});
      } else if (action === "service") {
        check(dateOK(input.due) && clean(input.notes,300), "Enter the next service date and notes.");
        tx.update(ref, {maintenance:input.due, serviceNotes:input.notes.trim(),updatedAt:stamp()});
        audit(bus.id,{due:input.due,notes:input.notes.trim()});
      } else {
        check(clean(input.detail,300), "Describe the incident.");
        const issue = collection("incidents").doc();
        tx.create(issue,{bus:bus.id,plate:bus.plate,detail:input.detail.trim(),state:"open",
          reported:new Date(now()).toISOString(),createdAt:stamp()});
        audit(issue.id);
      }
      return {};
    }
    if(action==="ackAbsence"){
      check(typeof input.id==="string" && /^[a-zA-Z0-9_-]{1,128}$/.test(input.id),"Check absence ID.");
      const notice=collection("absences").doc(input.id);
      check((await tx.get(notice)).exists,"Notice unavailable.");
      tx.update(notice,{acknowledged:true,acknowledgedAt:now()});
      audit(input.id);
      return {};
    }
    const trips = await read("trips");
    if (["update","finish","verify","resolveSOS","replace","approveRoute","saveAlternative"].includes(action)) {
      const trip = find(trips,input.id);
      const ref = collection("trips").doc(trip.id);
      if(action==="approveRoute"||action==="saveAlternative"){
        check(trip.state==="active","Trip is closed.");
        try{
          const events=tracking.interact(trip,input,{role:"owner"},now());
          enqueue(tx,db,uid,trip,events);
          if(action==="saveAlternative")tx.update(ref,{alternative:trip.alternative});
          else tx.update(ref,{alternative:[],route:trip.route,alerts:trip.alerts,diversion:trip.diversion,anchor:trip.anchor,offRoute:false});
        }catch(e){if(e instanceof SafetyError)check(false,e.message);throw e;}
      } else if(action==="update"){
        check(!("aboard" in input) && Number.isInteger(input.delay) && input.delay>=0 && input.delay<=1440,
          "Enter a delay only. Attendance comes from the assigned attendant.");
        tx.update(ref,{delay:input.delay,updatedAt:stamp()});
      } else if(action==="finish"){
        check(trip.ending && canFinish(trip), "Complete the attendant's end check and resolve every alert first.");
        tx.update(ref,{state:"finished",finishedAt:stamp()});
      } else if(action==="replace"){
        check(trip.sos?.category==="breakdown" && !trip.sos.transferredAt && !trip.replacement && !trip.ending,
          "Report a breakdown first. Resolve any end checks before transfer.");
        const bus = find(await read("buses"),input.bus);
        const incidents = await read("incidents");
        check(bus.active && bus.capacity>=trip.students.length &&
          !trips.some(t=>t.bus===bus.id || t.replacement?.bus===bus.id) &&
          !incidents.some(i=>i.bus===bus.id) && bus.checked===today &&
          checks.every(k=>bus.checks?.[k]===true) &&
          ["insurance","inspection","maintenance"].every(k=>dateOK(bus[k]) && bus[k]>=today),
          "Replacement bus must be available, compliant and have enough seats.");
        const next={bus:bus.id,plate:bus.plate,capacity:bus.capacity};
        if(trip.aboard===0){
          Object.assign(trip,next);
          trip.sos.transferredAt=now();
        }else trip.replacement=next;
        enqueue(tx,db,uid,trip,[{type:"replacement_dispatched",student:null,at:now(),
          phones:[...new Set([trip.driverPhone,trip.attendantPhone,...trip.students.filter(x=>
            ["expected","aboard"].includes(x.state)).map(x=>x.guardian)])]}]);
        tx.update(ref,{replacement:trip.replacement||null,alerts:trip.alerts,sos:trip.sos,
          bus:trip.bus,plate:trip.plate,capacity:trip.capacity,
          ...(trip.aboard===0?{fixes:{},pace:null,anchor:null,offRoute:false,lastDeviation:null}:{})});
      } else {
        try {
          applyEvent(trip,input,{role:"owner",uid},now());
          tx.update(ref,{students:trip.students,sos:trip.sos||null,alerts:activeAlerts(trip)});
        } catch(e) {
          if(e instanceof SafetyError)check(false,e.message);
          throw e;
        }
      }
      audit(trip.id,{student:input.student||null, replacement:input.bus||null,
        resolution:action==="resolveSOS"?input.detail.trim():null});
      return {};
    }
    if (action === "remove") {
      check(["buses","drivers"].includes(kind), "Unsupported record.");
      const row = find(await read(kind),input.id);
      check(!trips.some(t => t.bus === row.id || t.replacement?.bus === row.id || t.driver === row.id), "Record in use by an active trip.");
      if (kind === "buses") check(!(await read("incidents")).some(i => i.bus === row.id), "Resolve open incidents first.");
      if (kind === "drivers" && row.phone) tx.delete(access("driver",row.phone));
      const ref = collection(kind).doc(row.id);
      for (const label of kind === "buses" ? ["inspection","insurance"] : ["licence"])
        tx.delete(ref.collection("documents").doc(label));
      tx.delete(ref);
      audit(row.id);
      return {};
    }
    check(["dashboard","monitor","dispatch"].includes(action), "Unknown operation.");
    const data = {trips};
    for (const name of ["buses","drivers","attendants","incidents"]) data[name] = await read(name);
    if (action === "dispatch") {
      const {bus,driver,attendant} = input;
      const b = find(data.buses,bus), d = find(data.drivers,driver), a = find(data.attendants,attendant);
      for (const [role,row] of [["driver",d],["attendant",a]]) {
        row.authorized = !!row.phone && (await tx.get(access(role,row.phone))).data()?.active === true;
      }
      const reasons = blockers(data,{bus,driver,attendant},today);
      check(!reasons.length, reasons.join(". "));
      check(!trips.some(t=>t.replacement?.bus===bus),"Bus reserved for a transfer.");
      const coordinator=normalizeKenyanPhone(input.coordinator), headteacher=normalizeKenyanPhone(input.headteacher);
      check(coordinator && headteacher && new Set([coordinator,headteacher,d.phone,a.phone]).size===4,
        "Choose distinct crew, coordinator and headteacher contacts.");
      const period=input.period;
      check(["morning","afternoon"].includes(period),"Select morning or afternoon.");
      const absences=(await tx.get(collection("absences").where("until",">=",today))).docs.map(d=>d.data());
      let students,route;
      try {
        students=manifest(input,await read("students"),await read("parents"),trips,b);
        students=students.filter(s=>!absences.some(a=>a.student===s.id&&a.guardian===s.guardian&&travel.matches(a,today,period)));
        check(students.length,"No riders remain after scheduled absences.");
        route=tracking.snapshotRoute(students,input.passengers,await read("stops"),b.plate);
      } catch(e) {
        if(e instanceof SafetyError)check(false,e.message);
        throw e;
      }
      const guardians=[...new Set(students.map(s=>s.guardian))];
      check(!guardians.includes(a.phone),"The assigned attendant cannot confirm their own handover.");
      await Promise.all([["coordinator",coordinator],["headteacher",headteacher],
        ["driver",d.phone],["attendant",a.phone],...guardians.map(phone=>["parent",phone])]
        .map(async ([role,phone])=>{
          const assignment=(await tx.get(access(role,phone))).data();
          check(assignment?.active && assignment.uid, "Ask each assigned "+role+" to sign in by phone before dispatch.");
        }));
      const window=(await tx.get(collection("operations").doc("pilot"))).data();
      const measuring=!!window&&window.from<=today&&window.until>=today;
      const ref = collection("trips").doc(randomUUID());
      if (input.remember === true) {
        tx.update(collection("buses").doc(bus), {defaultDriver:driver, defaultAttendant:attendant,
          updatedAt:stamp()});
      }
      const departure={id:ref.id,alerts:[]};
      enqueue(tx,db,uid,departure,students.map(s=>({type:"reminder",at:now(),student:s.id,phones:[s.guardian]})));
      tx.create(ref,{route,period,measuring,pilotStart:measuring?window.from:null,date:today,useTracker:input.useTracker===true,students,coordinator,headteacher,alerts:departure.alerts,bus,driver,attendant,plate:b.plate,capacity:b.capacity,driverName:d.name,
        attendantName:a.name,driverPhone:d.phone,attendantPhone:a.phone,state:"active",
        temporary:input.remember !== true && Boolean(b.defaultDriver) &&
          (b.defaultDriver !== driver || b.defaultAttendant !== attendant),
        started:new Date(now()).toISOString(),aboard:0,delay:0,createdAt:stamp()});
      audit(ref.id,{bus,driver,attendant,remember:input.remember === true});
      return {};
    }
    const summary = {plan,name:profile.name,today,incidents:data.incidents,
      trips:trips.map(t=>{
        const {driverPhone,attendantPhone,fixes,preferences,chat,pilotStart,...rest}=t;
        return {...rest,tracking:tracking.live(t,"owner",null,now())};
      }), reminders:reminders(data,today)};
    if (action === "monitor") return summary;
    const notices=await tx.get(collection("absences").where("until",">=",today));
    return {...summary,absences:notices.docs.map(d=>({id:d.id,...d.data()})),buses:data.buses,drivers:data.drivers,attendants:data.attendants,
      parents:await read("parents"),students:await read("students"),stops:await read("stops")};
  });
};
