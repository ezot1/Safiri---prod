const test = require("node:test");
const assert = require("node:assert/strict");
const handler = require("../src/staff-access");
const owner = { uid: "chief", token: { email: "info@veritasglobaladvisory.org", email_verified: true } };
const admin = { uid: "school", token: {} };
const driver = { action: "invite", email: "driver@example.org", name: "Test Driver", plate: "KAA 123A" };
const id = "a".repeat(20);
function fixture() {
  const records = new Map([["admins/school", {}]]);
  const accounts = new Map();
  const snapshot = ref => ({
    exists: records.has(ref.path), get: k => records.get(ref.path)?.[k], ref,
    id: ref.path.split("/").pop(), data: () => records.get(ref.path)
  });
  const doc = path => ({
    path, get: async () => snapshot(doc(path)),
    create: async data => { assert(!records.has(path)); records.set(path, data); },
    update: async data => records.set(path, { ...records.get(path), ...data })
  });
  const db = {
    doc,
    collection: name => ({
      doc: (key = id) => doc(name + "/" + key),
      where: (field, op, value) => ({ limit: count => ({
        get: async () => ({ docs: [...records.keys()].filter(k =>
          k.startsWith(name + "/") && records.get(k)[field] === value
        ).slice(0, count).map(k => snapshot(doc(k))) })
      }) })
    }),
    runTransaction: async fn => fn({
      get: async ref => ref.get(),
      create: (ref, data) => { assert(!records.has(ref.path)); records.set(ref.path, data); },
      update: (ref, data) => records.set(ref.path, { ...records.get(ref.path), ...data })
    })
  };
  const auth = {
    createUser: async user => {
      if (accounts.has(user.email)) throw Object.assign(new Error(), { code: "auth/email-already-exists" });
      accounts.set(user.email, user);
    },
    getUserByEmail: email => accounts.get(email)
  };
  const run = handler(db, { auth, stamp: () => 1, HttpsError: class extends Error {
    constructor(code, message) { super(message); this.code = code; }
  } });
  return { records, accounts, send: (user, data) => run({ auth: user, data }) };
}
test("anonymous requests do not provision accounts and school admins cannot approve", async () => {
  const { send, accounts, records } = fixture();
  await send(null, { action: "request", name: "Test Admin", school: "Test School", email: "new@example.org" });
  assert.equal(accounts.size, 0);
  const approval = { action: "approve", id, confirmSchool: "Test School" };
  await assert.rejects(send(admin, approval), { code: "permission-denied" });
  await assert.rejects(send(admin, { action: "review" }), { code: "permission-denied" });
  assert.equal((await send(owner, { action: "review" })).items.length, 1);
  await send(owner, approval);
  const uid = accounts.get("new@example.org").uid;
  assert.equal(records.get("users/" + uid).role, "ADMIN");
  assert(records.has("admins/" + uid));
  const code = records.get("school_access/main").code;
  assert.equal((await send(null, { action: "resolve", code })).school, "Test School");
  await assert.rejects(send(null, { action: "resolve", code: "invalid" }), { code: "not-found" });
  records.get("school_requests/" + id).status = "pending";
  await assert.rejects(send(owner, approval), /already has a school/);
});
test("driver invitation binds the roster and bus to the Firebase UID, ignoring supplied role", async () => {
  const { send, records, accounts } = fixture();
  await assert.rejects(send(null, driver), { code: "permission-denied" });
  await assert.rejects(send({ uid: "parent", token: {} }, driver), { code: "permission-denied" });
  await send(admin, { ...driver, role: "ADMIN" });
  const uid = accounts.get(driver.email).uid;
  assert.equal(records.get("users/" + uid).role, "DRIVER");
  assert.equal(records.get("drivers/" + uid).busPlate, driver.plate);
  assert.equal(records.get("fleet_buses/bus_kaa_123a").driverUid, uid);
  assert(!records.has("admins/" + uid));
  await assert.rejects(send(admin, { ...driver, email: "second@example.org" }), /already has a driver/);
  assert.equal(accounts.size, 1);
});
test("an existing Firebase login cannot be promoted", async () => {
  const { send, accounts, records } = fixture();
  accounts.set(driver.email, { uid: "parent" });
  await assert.rejects(send(admin, driver), /another account/);
  assert(!records.has("drivers/parent"));
  assert(!records.has("users/parent"));
});

test("linkParent transfers access only to the verified parent account, after school confirmation", async () => {
  const {send, accounts, records} = fixture();
  const request = {action: "linkParent", studentId: "student1", name: "New Guardian",
    email: "new@example.org", previousEmail: "old@example.org", phone: "0700000000"};
  const student = {parentUid: "old", parentEmail: request.previousEmail, assignedBusPlate: "KAA 120A"};
  records.set("students/student1", student);
  records.set("users/new", {userId: "new", role: "PARENT"});
  accounts.set(request.email, {uid: "new", emailVerified: false});
  await assert.rejects(send(admin, request), {code: "failed-precondition"});
  accounts.get(request.email).emailVerified = true;
  await assert.rejects(send({uid:"other"}, request), {code: "permission-denied"});
  records.get("users/new").role = "DRIVER";
  await assert.rejects(send(admin, request), {code: "failed-precondition"});
  assert.equal(records.get("students/student1").parentUid, "old");
  records.get("users/new").role = "PARENT";
  await send(admin, {...request, parentUid: "wrong"});
  const linked = records.get("students/student1");
  assert.equal(linked.parentUid, "new");
  assert.equal(linked.parentEmail, request.email);
  assert.equal(linked.assignedBusPlate, student.assignedBusPlate);
  await assert.rejects(send(admin, request), {code: "failed-precondition"});
});
