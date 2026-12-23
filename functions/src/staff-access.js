// Privileged writes run only in the Admin SDK. All access collections are
// private under the default-deny Firestore rules.
const { randomBytes } = require("node:crypto");
const { isOwner, normalizeEmail, required, schoolCode } = require("./access-policy");

module.exports = function staffAccess(db, { auth, stamp, HttpsError }) {
  const school = db.doc("school_access/main");
  const requests = db.collection("school_requests");
  const invalid = message => new HttpsError("invalid-argument", message);
  const denied = () => new HttpsError("permission-denied", "This action requires an authorized administrator.");
  const conflict = message => new HttpsError("failed-precondition", message);

  return async request => {
    const { action, ...data } = request.data || {};
    const user = request.auth;
    const owner = isOwner(user);
    const field = (key, max) => required(data[key], max, invalid);
    if (action === "request") {
      const email = normalizeEmail(data.email, invalid);
      const name = field("name", 100);
      const schoolName = field("school", 120);
      const ref = requests.doc();
      // A repeated submission cannot overwrite someone else's pending request.
      await ref.create({ name, schoolName, email, status: "pending", createdAt: stamp() });
      return { message: "Request received. Wait for approval before activating your account." };
    }
    if (action === "resolve") {
      const record = await school.get();
      if (!record.exists || record.get("code") !== field("code", 16).toUpperCase())
        throw new HttpsError("not-found", "Check the code with your school.");
      return { school: record.get("name") };
    }
    if (!user) throw denied();
    if (action === "review") {
      if (!owner) throw denied();
      const list = await requests.where("status", "==", "pending").limit(25).get();
      return { items: list.docs.map(d => ({ id: d.id, email: d.get("email"), name: d.get("name"), school: d.get("schoolName") })) };
    }
    const admin = db.collection("admins").doc(user.uid);
    if (!owner && !(await admin.get()).exists) throw denied();
    if (action === "school") {
      const doc = await school.get();
      return { message: doc.exists ? doc.get("name") + " • Parent code " + doc.get("code") : "No school approved yet." };
    }
    if (action === "linkParent") {
      const studentId = field("studentId", 128);
      if (!/^[a-zA-Z0-9_-]+$/.test(studentId)) throw invalid("Check the student ID.");
      const email = normalizeEmail(data.email, invalid);
      const name = field("name", 100);
      const phone = field("phone", 30);
      if (phone.length < 3 || email.length > 160) throw invalid("Check the parent contact details.");
      const missing = () => conflict("Use the verified email of an active Safiri parent.");
      let parent;
      try {
        parent = await auth.getUserByEmail(email);
      } catch (error) {
        if (error.code === "auth/user-not-found") throw missing();
        throw error;
      }
      if (!parent?.uid || !parent.emailVerified || parent.disabled) throw missing();
      const student = db.doc("students/" + studentId);
      await db.runTransaction(async tx => {
        if (!owner && !(await tx.get(admin)).exists) throw denied();
        const account = await tx.get(db.doc("users/" + parent.uid));
        if (account.get("role") !== "PARENT" || account.get("userId") !== parent.uid) throw missing();
        const record = await tx.get(student);
        if (!record.exists) throw conflict("Student record is unavailable.");
        if (record.get("parentEmail") !== data.previousEmail) throw conflict("Parent details changed. Reload the student.");
        tx.update(student, { parentUid: parent.uid, parentName: name, parentPhone: phone,
          parentEmail: email, updatedAt: stamp() });
      });
      return { message: "Verified parent linked." };
    }
    const driver = action === "invite";
    let entry, name, email, plate, schoolName;
    if (driver) {
      name = field("name", 100);
      email = normalizeEmail(data.email, invalid);
      plate = field("plate", 24).toUpperCase().replace(/\s+/g, " ");
      if (!/^[A-Z0-9 -]{2,24}$/.test(plate)) throw invalid("Enter a valid bus plate.");
    } else {
      if (!owner || !["approve", "reject"].includes(action)) throw denied();
      const id = field("id", 64);
      if (!/^[a-zA-Z0-9]{20}$/.test(id)) throw invalid("Invalid request.");
      entry = requests.doc(id);
      const pending = await entry.get();
      if (pending.get("status") !== "pending") throw conflict("Request already processed.");
      if (action === "reject") {
        await entry.update({ status: "rejected", reviewedAt: stamp() }, { lastUpdateTime: pending.updateTime });
        return { message: "Request declined." };
      }
      ({ name, email, schoolName } = pending.data());
      if (field("confirmSchool", 120) !== schoolName) throw conflict("Confirm the exact school name.");
    }

    if (email.length > 160) throw invalid("Use a shorter staff email.");
    const findBus = async tx => {
      const buses = await tx.get(db.collection("fleet_buses").where("plate", "==", plate).limit(2));
      const bus = buses.docs[0];
      if (buses.size > 1 || (bus && bus.get("driverUid")))
        throw conflict("This bus already has a driver. Check the roster and retry with an unassigned plate.");
      return bus;
    };
    // Reserve a private, random UID before creating the Auth account. A retry
    // can resume a failed write, but can never promote an existing email user.
    const invite = db.collection("staff_invites").doc(Buffer.from(email).toString("base64url"));
    const role = driver ? "DRIVER" : "ADMIN";
    const uid = await db.runTransaction(async tx => {
      const prior = await tx.get(invite);
      if (driver) await findBus(tx);
      if (!driver && (await tx.get(school)).exists) throw conflict("This installation already has a school. Use a separate deployment for another school.");
      if (prior.exists) {
        if (prior.get("role") !== role || prior.get("source") !== (entry?.id || user.uid) || prior.get("status") !== "reserved")
          throw conflict("Already invited. Use Activate Account to resend the email.");
        return prior.get("uid");
      }
      const next = randomBytes(20).toString("hex");
      tx.create(invite, { uid: next, role, source: entry?.id || user.uid, status: "reserved", createdAt: stamp() });
      return next;
    });

    try {
      await auth.createUser({ uid, displayName: name, email });
    } catch (err) {
      if (!["auth/uid-already-exists", "auth/email-already-exists"].includes(err.code)) throw err;
      const same = await auth.getUserByEmail(email);
      if (same.uid !== uid || same.disabled) throw conflict("This email belongs to another account. No permissions changed.");
    }
    await db.runTransaction(async tx => {
      if (!owner && !(await tx.get(admin)).exists) throw denied();
      const reserved = await tx.get(invite);
      if (reserved.get("status") !== "reserved" || reserved.get("uid") !== uid) throw conflict("Invitation already processed.");
      if (driver) {
        const bus = await findBus(tx);
        const assignment = { driverUid: uid, driverName: name, status: "Active", updatedAt: stamp() };
        if (bus) tx.update(bus.ref, { ...assignment, lat: 0, lng: 0, speed: 0 });
        else tx.create(db.collection("fleet_buses").doc("bus_" + plate.toLowerCase().replace(/[^a-z0-9]/g, "_")),
          { ...assignment, plate, capacity: 22, studentCount: 0, occupancyCount: 0, lat: 0, lng: 0, speed: 0 });
        tx.create(db.collection("drivers").doc(uid), { uid, name, busPlate: plate, active: true, createdAt: stamp(), updatedAt: stamp() });
      } else {
        if ((await tx.get(entry)).get("status") !== "pending" || (await tx.get(school)).exists)
          throw conflict("Request no longer available. Refresh the list.");
        tx.create(school, { name: schoolName, code: schoolCode(), approvedBy: user.uid, createdAt: stamp() });
        tx.create(db.collection("admins").doc(uid), { uid, createdAt: stamp() });
        tx.update(entry, { status: "approved", reviewedAt: stamp(), reviewedBy: user.uid });
      }
      tx.create(db.collection("users").doc(uid), { userId: uid, displayName: name, email, role, createdAt: stamp(), updatedAt: stamp() });
      tx.update(invite, { status: "issued", issuedAt: stamp() });
    });
    return { sendTo: email, message: "Account approved." };
  };
};
