const { randomBytes } = require("node:crypto");
function isOwner(auth) {
  return !!auth?.uid && auth.token?.email_verified === true &&
    auth.token.email === "info@veritasglobaladvisory.org";
}
function required(value, max, error) {
  if (typeof value !== "string" || value.trim().length < 2 || value.trim().length > max || /[\x00-\x1f]/.test(value))
    throw error("Check the required fields.");
  return value.trim();
}
function normalizeEmail(value, error) {
  const email = required(value, 254, error).toLowerCase();
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email)) throw error("Enter a valid email address.");
  return email;
}
const schoolCode = () => randomBytes(6).toString("hex").toUpperCase();
module.exports = { isOwner, required, normalizeEmail, schoolCode };
