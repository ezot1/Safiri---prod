# Safiri | Utawala release plan

Decision 50E makes every agreed capability a prerequisite for the first school pilot. The sequence below orders engineering work. Each phase ends in internal testing with fictional records. No school starts live use until all phases pass.

Schools pay. Start with four or more schools in Utawala, then expand across Nairobi and later nationwide. The two promises are reliable arrival times and a clear account of each child's journey. Staff need a shared view of trips and attendance.

## 1. Identity, school boundaries and access

- Allow immediate access to an empty school workspace after email verification. Require a registration certificate, location, official contacts and phone verification before platform review. Block real student imports, manual student entry and tracking until approval.
- Replace legacy single-school access with school-scoped memberships. Migrate existing users without duplicating accounts. Match parent, driver and attendant phone OTP sign-ins to active school records. Never infer administrator access from a phone number.
- The roster candidate helper is a first step only. Connect Firebase phone authentication, query only matching records on the server, handle conflicting claims privately and bind accounts atomically. Recheck membership on every protected operation. Test number changes, account recovery, revoked users, school switching and denial across schools.
- Support one parent account for multiple children across schools, simultaneous tracking, individual alerts and attendance histories. Share access only with authorised guardians.
- Provide adjustable permissions for school roles, audit changes and revoke immediately. Keep default driver and attendant assignments. Log temporary replacements and expire access at trip end. Only a school-assigned replacement attendant takes over attendance.
- Implement consent, encryption, configurable retention and automatic deletion, exports, deletion requests, anonymised analytics and a privacy dashboard. Review retention and child-data handling before real data is collected.

## 2. School operations and fleet readiness

- Build web management and mobile monitoring, approvals and emergency response. Put urgent incidents above maps, active trips, attendance and delays. Offer validated manual entry and Excel/CSV templates, duplicate checks and import previews for people and buses.
- Track driver licences, insurance, inspections, document uploads, renewal reminders, maintenance, daily checks and incidents. Prevent new assignments with expired mandatory documents and show the reason to administrators.
- Verify with conflicting assignments, an expired document, a duplicate import, a revoked session and two schools with similar records.

## 3. Attendance and emergency drills

- Attendants record boarding and exit. Save pending events offline, sync once on reconnect and support emergency SMS fallback. Test duplicate submissions and outages on real devices.
- Accept listed guardians or a parent-authorised substitute verified by the school. If nobody authorised arrives, alert the parent and coordinator immediately. Keep the child supervised and apply the child's emergency plan after five minutes if unresolved.
- If a child remains marked aboard at trip end, alert the driver and parent simultaneously. Require a physical check. If the child cannot be located, notify the coordinator and headteacher together immediately. The coordinator leads. Only the assigned attendant closes the alert after an authorised guardian confirms safety in Safiri. Keep the original record and closure history.
- Provide SOS, incident categories, GPS sharing with authorised recipients, escalation, incident records and resolution tracking. Send urgent SMS and in-app alerts together, then prompt calls for unacknowledged alerts.
- For a breakdown, notify parents, dispatch a replacement, confirm each child individually, transfer tracking and refresh ETAs. Test a missing transfer and prevent silent trip closure.

## 4. Tracking, messaging and client applications

- Use driver GPS by default, support dedicated trackers and switch automatically to attendant GPS on failure. With no fresh source, show last position, timestamp and school contact. Pause ETAs until tracking returns.
- Show parents only their child's assigned trip from departure through that child's exit. Default alerts at ten minutes, five minutes and arrival must be adjustable.
- Administrators own routes. Suggest improvements and alternatives, detect deviations and update estimates. Route diversion requests go to the coordinator. If unreachable, allow approved alternatives or a safe detour flagged for immediate review.
- Support absences by trip, date range and recurrence, reminders, school acknowledgement and updates to rosters, routes and staff.
- Deliver Android including Huawei devices, iOS and SMS access for families without smartphones. Include English and Swahili, translation, quick messages, emergency calling, history and coordinator oversight. Disable driver messaging in motion. Use accessible map-first role screens with light and dark themes.
- Test live journeys, device switching, stale GPS, battery restrictions and simultaneous sibling trips. Verify location access ends independently for each child.

## 5. Finance, oversight and reporting

- Separate school transport fees from Safiri subscriptions. Implement M-Pesa and bank payments, invoices, instalments, receipts, reminders, balances, reconciliation, financial reports and accounting integrations. Test delayed and repeated payment callbacks, refunds and ledger reconciliation in sandboxes.
- Package subscriptions by school size and fleet. Interview schools and calculate SMS, maps, hosting, maintenance and support costs before pricing. Offer 30 days free followed by a discounted first term. Include renewal options, expiry reminders and a configurable 14-day default grace period. Restrict administrative features afterwards while protecting active trip safety.
- Provide a platform dashboard for verification, subscriptions, revenue, system health, support, audit logs, feature controls, usage and suspension. Limit access to individual student details.
- Support custom and scheduled email reports, trends, PDF and Excel. Cover attendance, trip history, punctuality, routes, drivers, finances, subscriptions, safety, fuel, maintenance and parent engagement. Test recipient permissions and school isolation.

## 6. Release evidence and pilot measurements

Record build IDs, devices, test outcomes, unresolved defects and sign-off for each phase. Require physical Android and iOS sign-in tests for each role, web access tests, security and load checks, offline drills, simulated emergencies, GPS measurements and structured feedback. Check signed builds against their configured authentication clients. Rehearse recovery and rollback. A unit test alone cannot clear a release gate.

Measure the following together on the central dashboard during the supervised pilot.

| Measure | Target | Proposed calculation |
| --- | --- | --- |
| Accountability | 100% | Trips with a verified outcome for every expected child divided by all ended trips, including unresolved trips in the denominator |
| Arrival accuracy | At least 90% within five minutes | Compare a fixed prediction per scheduled stop with recorded arrival. Report missing predictions separately and count them as misses |
| Location enquiries | 50% reduction | Compare calls per 100 trips against the same school's pre-pilot baseline |
| Parent adoption | At least 95% | Active participating households divided by eligible households. Report app and SMS use separately |

## Decisions still needed before acceptance

1. SMS-only families cannot currently satisfy the in-app guardian confirmation requirement. Define and test an authenticated alternative or require an authorised app user for each child. Never auto-close on timeout.
2. Agree on emergency acknowledgement deadlines, backup escalation if contacts are unreachable and procedures when both data and SMS fail.
3. Select bank and accounting partners with participating schools. Confirm pricing, discounts, privacy retention periods and the measurement window for adoption and baseline calls.
