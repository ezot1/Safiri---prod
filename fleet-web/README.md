# Safiri school operations

This is a staging candidate for the verified owner of each independent school. The legacy root school and its dashboards stay separate. Phase 1 provides school review, App Check and phone account matching. A coordinator who is not the school owner cannot use the web dashboard yet.

## Staging

1. Use a dedicated Firebase project with the named Firestore database configured in firebase.json. The functions currently use the same database name in safety.js. Ensure the staging web and Android apps both use the staging project.
2. Register a web app. Enable email/password and Google login, configure the authorized domain and register the web app for reCAPTCHA Enterprise App Check. Set up separate Android test credentials and App Check. Use test contacts and fictional records only.
3. Create a dedicated Firebase Hosting site, associate the web app and map it using firebase target:apply hosting fleet SITE_ID --project PROJECT_ID. Confirm /__/firebase/init.json returns that app's public configuration.
4. From fleet-web run npm install --ignore-scripts, npm test and npm run build on Node 22. Run node smoke.cjs with Chrome installed for the dashboard interaction test. Create dist/site-config.json with the public project ID and public reCAPTCHA Enterprise site key, for example {"projectId":"my-staging-project","siteKey":"web-site-key"}. Never include service credentials.
5. Install the functions dependencies. From the repository root deploy functions:schoolFleet, functions:schoolIdentity, firestore:rules and hosting:fleet to staging. No live deployment is part of this change.
6. Verify the school via Android. Sign in as its administrator. Import buses and parents first, then students, drivers and attendants. Saving an adult's phone number can enable a Phase 1 school role. Confirm the number and role before saving. Student imports are administrative records only. They do not give a phone account access to a child's history.
7. Upload current documents, record the next service and complete a daily vehicle check. Test concurrent dispatch from two browsers. Confirm that temporary crews leave the saved defaults unchanged. Report a fleet problem, acknowledge it on Android and resolve it on the web. Test the revoked session and cross-school cases before rollout.

## Boundaries

- Fleet registration and deletion now require the callable. Update Android clients before enforcing the new rules. In Registry, open Drivers to link an existing driver to a confirmed mobile number. This preserves the original ID and history, and refuses duplicate numbers or reassignment. Verify ownership before linking.
- Imports are atomic, append-only batches of up to 100 records. Each registry supports up to 2,000 records for this pilot. Use the generated CSV or single-sheet XLSX template and store phone and admission identifiers as text. Files up to 512 KiB are parsed locally. Confirmed imports are validated again on the server.
- Uploads are private JPEGs up to 512 KiB. An administrator must verify the contents and expiry dates. In-app reminders cover expired, missing and upcoming records within 30 days, using the Nairobi calendar. No outbound reminder messages are sent.
- The overview refreshes once per minute while visible and idle. Stops come from the Android workspace. This is a coordinate plot without a live GPS feed. Crew assignments are operational records, not grants to child data. Headcounts and delays are manual. Do not rely on a zero count as evidence of individual handover.
- This panel tracks fleet incidents. Child-level safety alerts, guardian confirmation, emergency calls and automatic escalation are separate Phase 3 work. Dispatch must not be used for live trips until these checks and the full release plan are complete.
