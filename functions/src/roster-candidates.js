const { normalizeKenyanPhone } = require("./payment-utils");

const validId = value => typeof value === "string" && /^[A-Za-z0-9_-]{1,128}$/.test(value);

// Inputs must come from Firebase callable auth and server-owned school rosters.
// This returns role candidates for sign-in only. Never use it to grant access.
// A first claim needs a separate transaction to bind the verified account.
// A conflicting binding requires school review, including for recycled numbers.
function rosterCandidates(auth, schools) {
  if (!validId(auth?.uid) || auth.token?.firebase?.sign_in_provider !== "phone") return [];
  const phone = normalizeKenyanPhone(auth.token.phone_number);
  if (!phone || !Array.isArray(schools)) return [];

  const matches = [];
  for (const school of schools) {
    if (!validId(school?.id) || school.verified !== true || school.active !== true ||
        !Array.isArray(school.members)) continue;
    for (const member of school.members) {
      if (member?.active !== true || !validId(member.id) ||
          !["parent", "driver", "attendant", "coordinator", "headteacher"].includes(member.role) ||
          normalizeKenyanPhone(member.phone) !== phone) continue;
      if (member.uid != null && member.uid !== auth.uid) continue;
      matches.push({
        schoolId: school.id,
        memberId: member.id,
        role: member.role,
        needsBinding: member.uid == null,
      });
    }
  }
  return matches;
}

module.exports = { rosterCandidates };

