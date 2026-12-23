#!/usr/bin/env bash
# Run from the checked-out Safiri repository in Google Cloud Shell.
set -euo pipefail
cd "$(dirname "$0")/.."
project=gen-lang-client-0802338314
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/functions/src" "$work/functions/test"
cp functions/package{,-lock}.json "$work/functions/"
cp functions/src/{access-policy,staff-access}.js "$work/functions/src/"
cp functions/test/{access-policy,staff-access}.test.js "$work/functions/test/"
# Isolate onboarding from unrelated billing parameters and notification triggers.
node - "$work" <<'JS'
const fs = require("node:fs");
const target = process.argv[2];
const database = require("./firebase.json").firestore[0].database;
const source = fs.readFileSync("functions/src/safety.js", "utf8");
const start = source.indexOf("const { onCall, HttpsError }");
if (start < 0 || !source.slice(start).includes("exports.staffAccess =")) throw Error("Missing callable");
fs.writeFileSync(target+"/functions/src/index.js",
  'const app = require("firebase-admin/app").initializeApp();\n' +
  'const database = require("firebase-admin/firestore").getFirestore(app,' + JSON.stringify(database) + ');\n' +
  source.slice(start));
fs.writeFileSync(target+"/firebase.json", JSON.stringify({functions:{source:"functions",codebase:"default"}}));
JS
cd "$work"
npm --prefix functions ci --ignore-scripts
npm --prefix functions test
node -e 'if (Object.keys(require("./functions")).join() !== "staffAccess") throw Error("Unexpected deployment contents")'
npx --yes firebase-tools@latest deploy --only functions:staffAccess --project "$project"
