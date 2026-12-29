const test = require("node:test");
const assert = require("node:assert/strict");
const identity = require("../src/school-identity");
const school = { uid: "schoolA", token: { email: "admin@example.org", email_verified: true } };
const owner = { uid: "owner", token: { email: "info@veritasglobaladvisory.org", email_verified: true } };
const parent = { uid: "phoneA", token: { phone_number: "+254700000000", firebase: { sign_in_provider: "phone" } } };
const submission = { action: "submit", location: "Utawala", certificate: Buffer.alloc(300, 255).toString("base64").replace(/^..../, "/9j/") };
const assignment = { action: "assign", phone: "0700 000 000", role: "parent" };
const match = { action: "match" };

function fixture(phoneNumber = "+254711111111") {
  const rows = new Map([["schools/schoolA", {ownerUid: "schoolA", name: "Demo School", administrator: "Demo"}]]);
  const snap = path => ({id: path.split("/").pop(), data: () => rows.get(path)});
  const db = {
    doc: path => path,
    collection: path => ({
      doc: (id = rows.size) => path + "/" + id,
      where: (key, op, value) => ({ limit: n => ({ get: async () => {
        const docs = [...rows.keys()].filter(k => k.startsWith(path + "/") && rows.get(k)[key] === value)
          .slice(0, n).map(snap);
        return { docs, size: docs.length };
      } }) }),
    }),
    runTransaction: fn => fn({
      get: ref => typeof ref === "string" ? snap(ref) : ref.get(),
      create: (key, data) => rows.set(key, data),
      set: (key, data) => rows.set(key, data),
      delete: key => rows.delete(key),
      update: (key, data) => rows.set(key, { ...rows.get(key), ...data }),
    }),
  };
  const invoke = identity(db, {
    HttpsError: Error, stamp: () => 1,
    auth: { getUser: async () => ({ emailVerified: true, email: school.token.email, phoneNumber }) },
  });
  const call = (auth, data) => invoke({ auth, data });
  const approve = async () => {
    await call(school, submission);
    const {schoolId, version} = await call(owner, {action:"next"});
    await call(owner, {action:"decide", schoolId, version, decision:"approved"});
  };
  return { rows, call, approve };
}

test("rejects self-approval, stale decisions and assignment before review", async () => {
  const {call} = fixture();
  await call(school, submission);
  await assert.rejects(call(school, assignment), /permission-denied/);
  await assert.rejects(call(school, {action:"next"}), /permission-denied/);
  const {schoolId, version} = await call(owner, {action:"next"});
  const decision = {action:"decide", schoolId, version, decision:"approved"};
  await assert.rejects(call(school, decision), /permission-denied/);
  await assert.rejects(call(owner, {...decision, version:"old"}), /permission-denied/);
  await call(owner, {...decision, decision:"rejected"});
  await call(school, submission);
  await assert.rejects(call(owner, decision), /permission-denied/);
});

test("phone, verified email, certificate and authentication required", async () => {
  const {call} = fixture(null);
  await assert.rejects(call(school, {...submission, phone: "0711111111"}), /failed-precondition/);
  await assert.rejects(call(null, match), /permission-denied/);
  await assert.rejects(call({...school, token:{}}, submission), /permission-denied/);
  await assert.rejects(fixture().call(school, {...submission,certificate:"invalid"}), /invalid-argument/);
});

test("approved assignment binds once, ignores spoofing and supports revocation", async () => {
  const {call, rows, approve} = fixture();
  await approve();
  assert.equal(rows.get("school_verifications/schoolA").certificate, null);
  await assert.rejects(call(school, {...assignment, role:"admin"}), /invalid-argument/);
  await call(school, assignment);
  const expected = {roles:[{schoolId:"schoolA",school:"Demo School",role:"parent"}]};
  assert.deepEqual(await call(parent, {...match,role:"admin",schoolId:"other"}), expected);
  await call(school, assignment);
  assert.deepEqual(await call({...parent,uid:"new"}, match), {roles:[]});
  await assert.rejects(call(school, {...match,phone:assignment.phone}), /permission-denied/);
  const grant = "schools/schoolA/parent_access/phoneA";
  assert.equal(rows.get(grant).phone, parent.token.phone_number);
  await call(school, {...assignment,action:"revoke"});
  assert.equal(rows.has(grant), false);
  assert.deepEqual(await call(parent, match), {roles:[]});
});

test("changed school identity invalidates prior approval", async () => {
  const {call, rows, approve} = fixture();
  await approve();
  await call(school, assignment);
  rows.get("schools/schoolA").name = "Changed";
  await assert.rejects(call(school, assignment), /permission-denied/);
  assert.deepEqual(await call(parent, match), {roles:[]});
});
