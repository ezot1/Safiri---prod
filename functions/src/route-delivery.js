// One school per named database. Never trust a recipient list from an Android client.
async function recipients(db, alert) {
  const admins = await db.collection("admins").get();
  const audience = new Set(admins.docs.map(doc => doc.id));
  const parents = new Set();
  const plate = alert?.busPlate;
  // An old, unscoped alert must never fan out to every family.
  if (typeof plate === "string" && plate.trim()) {
    const [students, drivers] = await Promise.all([
      db.collection("students").where("assignedBusPlate", "==", plate).get(),
      db.collection("drivers").where("busPlate", "==", plate).get(),
    ]);
    for (const student of students.docs) {
      const uid = student.get("parentUid");
      if (typeof uid === "string" && uid && !uid.includes("/")) {
        parents.add(uid);
        audience.add(uid);
      }
    }
    for (const driver of drivers.docs) {
      if (driver.get("active") === true) audience.add(driver.id);
    }
  }
  audience.delete(alert.authorUid);
  return { audience, parents };
}

// Data-only messages let the app reject notifications for a previous user
// of the same phone. Fetch any sensitive content under current Firestore rules.
const { setTimeout: pause } = require("node:timers/promises");
const transient = new Set(["messaging/server-unavailable", "messaging/unavailable",
  "messaging/internal-error", "app/network-error"]);
const expired = new Set(["messaging/registration-token-not-registered", "messaging/invalid-registration-token"]);

async function deliver(db, messaging, audience, data, wait = pause) {
  const messages = [];
  const refs = [];
  for (const uid of audience) {
    const tokens = await db.collection("users").doc(uid).collection("device_tokens").get();
    for (const doc of tokens.docs) {
      const token = doc.get("token");
      if (!token || typeof token !== "string" || doc.get("platform") !== "android") continue;
      messages.push({ token, data: { ...data, recipientUid: uid },
        android: { priority: "high", ttl: 10 * 60 * 1000 } });
      refs.push(doc.ref);
    }
  }
  let sent = 0;
  let failed = 0;
  for (let i = 0; i < messages.length; i += 500) {
    let pending = messages.slice(i, i + 500).map((message, j) => ({message, ref:refs[i+j]}));
    for (let attempt = 0; pending.length && attempt < 3; attempt++) {
      if (attempt) await wait(1000 * 2 ** (attempt - 1));
      let responses;
      try {
        ({responses} = await messaging.sendEach(pending.map(item => item.message)));
      } catch (error) {
        if (transient.has(error.code)) continue;
        failed += pending.length;
        pending = [];
        break;
      }
      const retry = [];
      for (const [j, item] of pending.entries()) {
        const result = responses[j];
        if (result?.success) {
          sent++;
          continue;
        }
        const code = result?.error?.code;
        if (expired.has(code)) await item.ref.delete();
        else if (transient.has(code)) retry.push(item);
        else failed++;
      }
      pending = retry;
    }
    failed += pending.length;
  }
  return {sent, failed};
}

module.exports = { recipients, deliver };
