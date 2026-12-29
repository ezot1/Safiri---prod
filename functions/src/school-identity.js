const { randomUUID } = require("node:crypto");
const { isOwner, required } = require("./access-policy");
const { normalizeKenyanPhone } = require("./payment-utils");
const { rosterCandidates } = require("./roster-candidates");

function status(profile, review) {
  if (!profile || !review || profile.name !== review.name ||
      profile.administrator !== review.administrator) return "unverified";
  return review.status;
}

// All paths below except schools are server-only. No grant in the legacy
// admins or drivers collections is ever made by this workflow.
module.exports = function identity(db, { HttpsError, stamp, auth }) {
  const fail = (code, message) => { throw new HttpsError(code, message); };
  const deny = () => fail("permission-denied", "School access unavailable.");
  const invalid = msg => new HttpsError("invalid-argument", msg);
  const id = value => {
    if (typeof value !== "string" || !/^[A-Za-z0-9_-]{1,128}$/.test(value)) deny();
    return value;
  };
  const profile = uid => db.doc("schools/" + id(uid));
  const verification = uid => db.doc("school_verifications/" + id(uid));
  const roster = db.collection("school_roster");
  const audit = (tx, uid, actor, action, target = uid) =>
    tx.create(db.collection("school_audit").doc(), { uid, actor, action, target, at: stamp() });

  return async request => {
    const user = request.auth;
    if (!user?.uid) deny();
    const uid = id(user.uid);
    const data = request.data || {};
    const { action } = data;
    if (action === "match") {
      const phone = normalizeKenyanPhone(user.token.phone_number);
      if (!phone || user.token.firebase?.sign_in_provider !== "phone") deny();
      return db.runTransaction(async tx => {
        const rows = await tx.get(roster.where("phone", "==", phone).limit(51));
        if (rows.size > 50) fail("resource-exhausted", "Contact school support.");
        const groups = new Map();
        for (const doc of rows.docs) {
          const record = doc.data();
          if (!record.active) continue;
          const key = id(record.schoolId);
          if (!groups.has(key)) {
            const school = (await tx.get(profile(key))).data();
            const check = (await tx.get(verification(key))).data();
            if (status(school, check) !== "approved") continue;
            groups.set(key, { id: key, name: school.name, verified: true, active: true, members: [] });
          }
          groups.get(key).members.push({ ...record, id: doc.id });
        }
        const matches = rosterCandidates(user, [...groups.values()]);
        for (const item of matches) {
          if (!item.needsBinding) continue;
          tx.update(roster.doc(item.memberId), { uid, boundAt: stamp() });
          if (item.role === "parent") {
            tx.set(db.doc("schools/" + item.schoolId + "/parent_access/" + uid), {
              phone: "+" + phone, assignedAt: stamp(),
            });
          }
          audit(tx, item.schoolId, uid, "bind", item.memberId);
        }
        return { roles: matches.map(({ schoolId, role }) =>
          ({ schoolId, role, school: groups.get(schoolId).name })) };
      });
    }

    if (user.token.firebase?.sign_in_provider === "phone" || !user.token.email_verified || !user.token.email) deny();
    if (action === "next" || action === "decide") {
      if (!isOwner(user)) deny();
      if (action === "next") {
        const list = await db.collection("school_verifications").where("status", "==", "pending").limit(2).get();
        const doc = list.docs.find(item => item.id !== uid);
        return doc ? { ...doc.data(), schoolId: doc.id } : {};
      }
      const target = id(data.schoolId);
      if (target === uid || !["approved", "rejected"].includes(data.decision)) deny();
      return db.runTransaction(async tx => {
        const ref = verification(target);
        const row = (await tx.get(ref)).data();
        const school = (await tx.get(profile(target))).data();
        if (!row || row.version !== data.version || row.status !== "pending") deny();
        if (data.decision === "approved" && status(school, row) !== "pending") deny();
        tx.update(ref, { status: data.decision, reviewer: uid, reviewedAt: stamp(), certificate: null });
        audit(tx, target, uid, data.decision);
        return { status: data.decision };
      });
    }
    const account = action === "submit" ? await auth.getUser(uid) : null;
    return db.runTransaction(async tx => {
      const ref = verification(uid);
      const school = (await tx.get(profile(uid))).data();
      if (!school || school.ownerUid !== uid) deny();
      const review = (await tx.get(ref)).data();
      const state = status(school, review);
      if (action === "status") return { status: state };
      if (action === "submit") {
        if (["approved", "pending"].includes(state)) deny();
        const phone = normalizeKenyanPhone(account.phoneNumber);
        if (!phone || account.disabled || !account.emailVerified || account.email !== user.token.email)
          fail("failed-precondition", "Verify your school phone and email first.");
        const location = required(data.location, 180, invalid);
        const certificate = data.certificate;
        if (typeof certificate !== "string" || certificate.length > 700000 ||
            !/^\/9j\/[a-zA-Z0-9+/]+={0,2}$/.test(certificate) ||
            Buffer.from(certificate, "base64").length < 256)
          throw invalid("Choose a JPEG certificate up to 512 KB.");
        tx.set(ref, { name: school.name, administrator: school.administrator, phone,
          email: account.email, location, certificate, version: randomUUID(), status: "pending", at: stamp() });
        audit(tx, uid, uid, "submit");
        return { status: "pending" };
      }
      if (state !== "approved") deny();
      const phone = normalizeKenyanPhone(data.phone);
      const role = data.role;
      if (!phone || !["parent", "driver", "attendant"].includes(role) ||
          !["assign", "revoke"].includes(action)) throw invalid("Check role and phone.");
      const key = require("node:crypto").createHash("sha256").update(JSON.stringify([uid,phone,role])).digest("hex");
      const entry = roster.doc(key);
      const existing = (await tx.get(entry)).data();
      if (action === "assign") {
        if (!existing?.active) tx.set(entry, { schoolId: uid, phone, role, active: true, at: stamp() });
      } else {
        if (!existing?.active) fail("not-found", "No active assignment.");
        if (role === "parent" && existing.uid)
          tx.delete(db.doc("schools/" + uid + "/parent_access/" + id(existing.uid)));
        tx.delete(entry);
      }
      audit(tx, uid, uid, action, key);
      return { status: "approved" };
    });
  };
};
