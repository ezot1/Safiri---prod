const test = require("node:test");
const assert = require("node:assert/strict");
const { rosterCandidates } = require("../src/roster-candidates");

const auth = { uid: "user1", token: { phone_number: "+254700000000", firebase: { sign_in_provider: "phone" } } };
const member = { id: "m1", phone: "0700 000-000", active: true, role: "parent" };
const school = { id: "s1", verified: true, active: true, members: [member] };

test("first claim exposes only a candidate and requires binding", () => {
  assert.deepEqual(rosterCandidates(auth, [school]), [
    { schoolId: "s1", memberId: "m1", role: "parent", needsBinding: true },
  ]);
});

test("requires phone authentication even for an account with a phone number", () => {
  for (const a of [null, {}, { ...auth, token: { ...auth.token, firebase: { sign_in_provider: "password" } } },
    { ...auth, token: { ...auth.token, phone_number: null } }]) {
    assert.deepEqual(rosterCandidates(a, [school]), []);
  }
});

test("keeps schools and roles separate, including attendant and driver", () => {
  const schools = ["parent", "attendant", "driver"].map((role, i) => ({
    ...school, id: "s" + i, members: [{ ...member, uid: auth.uid, role }],
  }));
  assert.deepEqual(rosterCandidates(auth, schools).map(m => [m.schoolId, m.role, m.needsBinding]),
    [["s0","parent",false], ["s1","attendant",false], ["s2","driver",false]]);
});

test("no candidates from inactive or unverified schools or malformed records", () => {
  for (const change of [{ active: false }, { verified: false }, { id: "../x" }, { members: null }])
    assert.deepEqual(rosterCandidates(auth, [{ ...school, ...change }]), []);
});

test("rejects privileged roles, other accounts, revoked and unmatched numbers", () => {
  const members = [{ role: "admin" }, { role: "owner" }, { uid: "previous" }, { active: false },
    { phone: "0711111111" }, { phone: "" }].map(change => ({ ...member, ...change }));
  assert.deepEqual(rosterCandidates(auth, [{ ...school, members }]), []);
});
