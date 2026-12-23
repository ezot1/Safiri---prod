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
async function deliver(db, messaging, audience, data) {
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
  let failed = false;
  for (let i = 0; i < messages.length; i += 500) {
    const batch = await messaging.sendEach(messages.slice(i, i + 500));
    for (const [j, result] of batch.responses.entries()) {
      if (result.success) continue;
      if (["messaging/registration-token-not-registered", "messaging/invalid-registration-token"]
        .includes(result.error?.code)) await refs[i+j].delete();
      else failed = true;
    }
  }
  if (failed) throw new Error("Temporary push failure");
  return messages.length;
}

module.exports = { recipients, deliver };
