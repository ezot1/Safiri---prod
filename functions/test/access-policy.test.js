const test = require("node:test");
const assert = require("node:assert/strict");
const { isOwner, normalizeEmail, required, schoolCode } = require("../src/access-policy");
test("only the existing verified platform owner may approve schools", () => {
  const token = { email: "info@veritasglobaladvisory.org", email_verified: true };
  assert.equal(isOwner({ uid: "a", token }), true);
  assert.equal(isOwner({ uid: "a", token: { ...token, email_verified: false } }), false);
  assert.equal(isOwner({ uid: "a", token: { ...token, email: "other@example.org", role: "ADMIN" } }), false);
  assert.equal(isOwner(null), false);
});
test("staff contact fields and school codes", () => {
  assert.equal(normalizeEmail("  Staff@School.org  ", Error), "staff@school.org");
  for (const invalid of ["", null, {}, "a@b", "a b@example.org"])
    assert.throws(() => normalizeEmail(invalid, Error));
  assert.throws(() => required("a".repeat(121), 120, Error));
  assert.match(schoolCode(), /^[0-9A-F]{12}$/);
});
