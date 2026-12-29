const { normalizeKenyanPhone } = require("./payment-utils");
const { createHash } = require("node:crypto");

const rosterKey = (uid, phone, role) =>
  createHash("sha256").update(JSON.stringify([uid, phone, role])).digest("hex");
const day = (time = Date.now()) => new Date(time + 3 * 3600000).toISOString().slice(0, 10);
const dateOK = s => typeof s === "string" && /^20\d\d-\d\d-\d\d$/.test(s) &&
  Number.isFinite(Date.parse(s)) && new Date(s).toISOString().slice(0, 10) === s;
const plateId = s => String(s || "").replace(/[ -]/g, "").toUpperCase();
const kinds = ["buses", "drivers", "attendants", "parents", "students"];
const checks = ["brakes", "tyres", "lights", "seatbelts", "exits"];
const clean = (s, max = 100) => typeof s === "string" && s.trim().length >= 2 &&
  s.trim().length <= max && !/[\x00-\x1f]/.test(s) ? s.trim() : "";
function keys(kind, row) {
  if (kind === "buses") return [plateId(row.plate)];
  if (kind === "students") return [row.admission?.toUpperCase()];
  return [normalizeKenyanPhone(row.phone), row.email?.toLowerCase()].filter(Boolean);
}

function preview(kind, rows, data) {
  const seen = new Set(data[kind].flatMap(r => keys(kind, r)));
  return rows.map((raw, i) => {
    const input = raw || {};
    const out = {};
    const errors = [];
    if (kind === "buses") {
      out.plate = clean(input.plate, 24).toUpperCase();
      out.capacity = Number(input.capacity);
      if (!/^[A-Z0-9 -]+$/.test(out.plate) || plateId(out.plate).length < 2) errors.push("Invalid plate");
      if (!/^\d{1,3}$/.test(String(input.capacity)) || out.capacity < 1 || out.capacity > 120)
        errors.push("Capacity must be 1 to 120");
      out.active = true;
    } else {
      out.name = clean(input.name);
      if (!out.name) errors.push("Name required");
      if (kind === "students") {
        out.admission = clean(input.admission, 40).toUpperCase();
        out.guardian = normalizeKenyanPhone(input.guardian);
        if (!out.admission) errors.push("Admission number required");
        if (!out.guardian || !data.parents.some(p => p.phone === out.guardian))
          errors.push("Import the guardian as a parent first");
      } else {
        out.phone = normalizeKenyanPhone(input.phone);
        if (!out.phone) errors.push("Invalid Kenyan mobile number");
        if (kind === "drivers") {
          out.email = clean(input.email, 160).toLowerCase();
          if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(out.email)) errors.push("Invalid driver email");
          out.busPlate = "";
        }
        out.active = true;
      }
    }
    const ids = keys(kind, out);
    if (ids.some(id => seen.has(id))) errors.push("Duplicate in school or file");
    ids.forEach(id => seen.add(id));
    return { line:i+2, record: out, errors };
  });
}

function reminders(data, today) {
  const list = [];
  for (const group of ["drivers", "buses"]) {
    const labels = group === "drivers" ? ["licence"] : ["insurance", "inspection", "maintenance"];
    for (const row of data[group]) {
      for (const label of labels) {
        const due = row[label];
        if (!dateOK(due) || due <= day(Date.parse(today) + 30 * 86400000))
          list.push({ name:row.plate || row.name, label, due:due || "missing",
            blocked:!dateOK(due) || due < today });
      }
    }
  }
  return list;
}

function blockers(data, trip, today) {
  const bus = data.buses.find(b => b.id === trip.bus);
  const driver = data.drivers.find(d => d.id === trip.driver);
  const attendant = data.attendants.find(a => a.id === trip.attendant);
  const reasons = [];
  if (!bus?.active) reasons.push("Select an active bus");
  if (!driver?.active || !driver.authorized) reasons.push("Driver has no active phone assignment");
  if (!attendant?.active || !attendant.authorized) reasons.push("Attendant has no active phone assignment");
  if (driver?.phone && driver.phone === attendant?.phone) reasons.push("Driver and attendant must be different people");
  for (const [record, label] of [[driver,"licence"],[bus,"insurance"],[bus,"inspection"],[bus,"maintenance"]]) {
    if (!dateOK(record?.[label]) || record[label] < today) reasons.push(label + " missing or overdue");
  }
  if (bus?.checked !== today || !checks.every(c => bus?.checks?.[c] === true))
    reasons.push("Complete today's safety check");
  if (data.incidents.some(i => i.bus === trip.bus && i.state !== "resolved"))
    reasons.push("Unresolved incident on this bus");
  const phones = [driver?.phone, attendant?.phone].filter(Boolean);
  for (const other of data.trips.filter(t => t.state === "active")) {
    if (other.bus === trip.bus) reasons.push("Bus already in use");
    if (phones.some(phone => [other.driverPhone,other.attendantPhone].includes(phone)))
      reasons.push("Crew member already on a trip");
  }
  return [...new Set(reasons)];
}
module.exports = { rosterKey, kinds, checks, dateOK, clean, day, preview, reminders, blockers };
