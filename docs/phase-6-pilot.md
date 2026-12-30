# Safiri release review and Utawala measurement guide

Status at implementation: internal simulation only. No physical role checks, production sign-off or school approval has been recorded. Do not mark real tests complete using synthetic data.

## Collect release evidence

Use the verified platform account at /#platform. Open the exact candidate commit or immutable release ID. Keep a private manifest mapping that ID to the signed mobile artifacts, backend and dashboard builds. The initial checklist is empty. Use the same ID for every review of that candidate. The six sections follow the Utawala release plan.

Record device model, OS or test system, result and a reference to a dated test record. Record a defect for each failed or blocked check. Keep credentials, personal details, pictures of children and GPS traces outside these fields. Record each check individually. Only the platform owner can sign in phase order. Changing a check reopens its phase and all following phases. The server keeps revisions in release_candidates/{build}/history. Sign-off is a human attestation. It does not trigger deployment.

1. Test physical Android, Huawei EMUI and iOS sign-in for parent, driver, attendant, coordinator, headteacher and administrator. Verify assigned school, role selection, revoked access, session changes and logout. Unsupported role flows stay blocked. Test both dashboard access levels and refusal of a different school's data.
2. Import fictional rosters, dispatch across schools, and verify invalid documents and concurrent bookings are rejected. Compare emulator latency with a staging run at the agreed school load. Record error count, p95 latency, concurrent users and deadline.
3. Run the [handover drills](../fleet-web/README.md) with fictional people. Restart the offline attendant app, rejoin and check for duplicate events. Rehearse SOS, breakdown, missing guardian and missing child. Record escalation and recovery times. No automatic closure on timeout.
4. Follow [GPS staging](phase-4-staging.md) on real devices. Compare field times against the frozen estimates. Test backup switching, battery saving, offline operation and sibling privacy. Record actual SMS receipt separately. Confirm the school's SMS-only family procedure.
5. Verify [provider setup](provider-setup.md) in isolated sandboxes and [finance controls](phase-5-staging.md). Provider activation remains deferred. Record decisions about pricing, data retention, accounting and recipients.
6. Use fictional data to rehearse the restore and rollback below. Review role permissions, participant feedback and the measurement definitions before signing. The dashboard shows data as it arrives, including incomplete results. Measurements do not clear the checklist.

## Signed client checks

Use trusted local builds only. The Android SDK tools apksigner, apkanalyzer and aapt2 must be on PATH. Use the deployed signing certificate fingerprint and corresponding Firebase client download. On macOS use an extracted, signed production app with its Firebase configuration and Apple team ID.

```sh
python3 scripts/check_mobile_build.py --project "$PROJECT" android "$APK" "$GOOGLE_SERVICES_JSON" --sha256 "$RELEASE_CERT_SHA256"
python3 scripts/check_mobile_build.py --project "$PROJECT" ios "$SIGNED_APP" --team "$APPLE_TEAM" --scheme "$ENCODED_FIREBASE_APP_ID"
```

Record binary digest and test reference. These checks inspect signatures, client settings and entitlements. They cannot verify remote console settings, installed behaviour or message delivery. The fixture tests deliberately use synthetic identifiers.

## Pilot measures

After clearance, start with at least four Utawala schools. Each school opens Pilot, checks the enrolled roster and enters dates before dispatch. Use the same definition of a location call before and during the pilot. Set the baseline from the school's actual records. The service supports a maximum of 91 calendar days and 2,000 journeys per window. Use a smaller window for large fleets. Closing a window and starting another archives its previous summary. The platform owner can select a school to review all four measures together without seeing the underlying household list.

- Accountability target 100%. Finished journeys, journeys in end checks and overdue journeys from earlier Nairobi service days count. Every child needs a recorded absence, documented release or completed safety check. Trips with pending safety work count against the rate.
- Arrival target 90% within five minutes. For each scheduled stop, use the first prediction from a fresh selected fix outside the arrival zone. Compare to recorded arrival including the five-minute boundary. Missing predictions and missing arrivals count as misses. A missing route prevents a pass.
- Location enquiry reduction target 50%. Record cumulative location enquiries in Pilot. Compare per 100 ended trips with the same school's pre-pilot rate. A zero baseline or missing count is unavailable.
- Adoption target 95%. One enrolled guardian phone at setup represents one household. Count a verified parent's active trip view or school-confirmed SMS participation. Report both channels and count overlap once. Never infer participation from a queued text.

Ask each participating role to rate the ease of signing in, checking ETA, using safety tools, communicating and checking fees where relevant. Record one score per question, from 1 very difficult to 5 very easy. Record any unresolved issue separately in the candidate evidence. Avoid identifiers in notes.

## Recovery and rollback

Use isolated staging and fictional records. Record the previous approved release ID and a verified backup before any change. Pause new dispatches, keep active safety workflows running and identify the coordinator responsible for each open trip. Restore a copy to a separate staging database. Compare trip IDs, rider outcomes, event versions, pending SOS and receipts. Replay queued events twice and verify counts remain stable. Test the previous compatible clients and backend against the restored copy. Record time to recover, missing records and the sign-off reference. Never replace live journey records with an older snapshot. If compatibility fails, keep rollout paused and reconcile with the school. The automated emulator test restores a single synthetic trip to an isolated path. It does not demonstrate a production backup restore.
