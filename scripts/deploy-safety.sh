#!/usr/bin/env bash
# Run in authenticated Cloud Shell. Only the selected Safiri database and
# the three safety functions are in scope. Never load billing parameters.
set -euo pipefail
cd "$(dirname "$0")/.."
project=gen-lang-client-0802338314
db=ai-studio-android-safiri-50dfd15d-a4b4-46df-a41c-15b322f89f7e
case "${1:-}" in
  --check|--deploy|--functions-only) ;;
  *) echo "Specify --check, --deploy or --functions-only" >&2; exit 2 ;;
esac
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/functions/src" "$work/functions/test"
cp firebase.json firestore.rules "$work/"
cp functions/package{,-lock}.json "$work/functions/"
cp functions/src/{safety,staff-access,access-policy,route-delivery,notification-bridge,alert-message}.js "$work/functions/src/"
cp functions/test/{staff-access,access-policy,route-delivery,notification-bridge,alert-message}.test.js "$work/functions/test/"
printf '%s\n' 'module.exports = require("./safety");' > "$work/functions/src/index.js"
cd "$work"
npm --prefix functions ci --ignore-scripts --no-fund --no-audit
npm --prefix functions test
node - "$db" <<'JS'
const assert = require("node:assert/strict");
const database = process.argv[2];
assert.deepEqual(require("./firebase.json").firestore, [{database, rules:"firestore.rules"}]);
const functions = require("./functions");
assert.deepEqual(Object.keys(functions).sort(), [
  "notifyOnActiveAlert", "notifyParentOnStudentStatusChange", "staffAccess"
]);
for (const key of ["notifyOnActiveAlert", "notifyParentOnStudentStatusChange"]) {
  assert.equal(functions[key].__endpoint.eventTrigger.eventFilters.database, database);
}
JS
if [[ $1 = --check ]]; then echo "Safety deployment package verified."; exit 0; fi
targets="functions:staffAccess,functions:notifyOnActiveAlert,functions:notifyParentOnStudentStatusChange"
if [[ $1 = --deploy ]]; then targets="firestore:rules,$targets"; fi
npx --yes firebase-tools@latest deploy --project "$project" --only "$targets"
