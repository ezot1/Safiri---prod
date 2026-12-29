# Live journey staging

Use fictional students, a separate Firebase project, a test SMS endpoint and supervised devices. The existing Phase 3 attendance and handover checks still apply.

## Prepare the school

1. Follow the fleet dashboard setup. Update schoolFleet, schoolIdentity, schoolTrips, trackerPosition, tripAlert and checkHandovers together in staging. Finish older trips before upgrading. Keep App Check enabled.
2. Use separate verified phone accounts for the crew, coordinator, headteacher and families. Match each number to the school roster. A basic phone can receive OTP and outbound SMS. Initial binding still needs a trusted app device. Guardian safety confirmation requires Safiri. Never accept an SMS as a substitute.
3. In Android, map stops and check their order and coordinates. In Dispatch, choose a trip period and a mapped stop per rider. Check the absence list and acknowledge notices. A matching absence removes an expected rider from routing. A boarded child must remain on the manifest.
4. Start driver GPS on the assigned phone. Enable backup sharing on the attendant phone. Check location permissions and the ongoing sharing indicator. After a vehicle transfer, verify the replacement plate and restart sharing.
5. Optional tracker integration uses a dedicated Firebase identity per device with trackerSchool and trackerBus custom claims set by a trusted administrator. Select tracker at dispatch. Call trackerPosition with schoolId, bus, lat, lng, accuracy in metres, at in epoch milliseconds and optional speed in metres per second. Device credentials and App Check tokens stay outside the repository.

## Delivery and device checks

- Configure SMS_WEBHOOK_URL and SMS_WEBHOOK_TOKEN on the staging notification function. Use a receiver that deduplicates by event ID and recipient. Test the departure reminder, default 10 and 5 minute alerts and arrival. Confirm mute and custom thresholds. Verify failed deliveries separately from push. Never include child names or coordinates in external notifications.
- Try Android with and without Google Play services, including Huawei EMUI. Test phone sign-in and App Check before relying on location fallback. Lock the phone, restrict battery use, lose data and revoke location. Confirm backup takeover, stale timestamps and paused estimates after 45 seconds without fresh data. Check foreground and background delivery separately.
- On macOS, install XcodeGen. Add the staging GoogleService-Info.plist under ios/Safiri and set FIREBASE_AUTH_SCHEME in ios/project.yml to the encoded Firebase app ID. Run xcodegen generate in ios. Open Safiri.xcodeproj, select the signing team, configure push, APNs and device App Check, then test on an iPhone running iOS 17 or later. Register only staging simulator debug tokens. The unsigned build checks compilation only.
- Use siblings on separate buses and at different stops. Release one rider. Verify the next refresh removes that child's stop and removes the entire location feed if no linked riders remain on that trip. Verify a different family cannot access either feed. Check moving drivers cannot read or send messages. Test English and Swahili quick replies. Free text stays in its original language. Active trip history is limited to the last 100 messages across the trip.
- Test diversion review, an approved alternative and a replacement bus. The estimate uses straight segments, recent speed and 45 seconds per intermediate stop. The nearest-stop suggestion cannot check traffic, road restrictions or safe turns. Review the route before approving. A deviation over 750 metres from the current segment is a prompt for human review.

## Remaining release gates

Record device models, elapsed time, battery consumption, alert receipt, false arrivals and observed versus estimated arrival times in the pilot. Verify signed Apple builds, SMS provider delivery, and hardware tracker integration separately. iOS covers journey visibility, parent notices and crew sharing. Continue using Android for attendant checklists and full incident workflows.
