# Phase 5 pilot

Use the Firestore emulator and a separate staging project with fictitious schools. Changes to the repository do not update production.

## School operations

Deploy schoolFleet, schoolTrips, schoolIdentity, transportSettlement and schoolSummaries in staging with the existing named database and App Check. Build the fleet dashboard and mobile clients. Parent accounts require the current phone roster binding and an enrolled child.

1. In Finance, issue one KES invoice per student and term. Use the year in each term label. Record money only after checking the actual M-Pesa or bank statement. The form never initiates a transfer.
2. Record partial or full payments using the original reference. Match the statement reference and signed amount during reconciliation. A refund must reference the original positive entry and a new refund reference. Enter positive amounts for the refund form and negative amounts when matching refunded entries. Do not edit posted amounts.
3. Parents open Transport fees and receipts on the assigned Android or iOS school account. The school can post a daily in-app reminder per open invoice. A reminder appears when parents reopen this section. No SMS is sent.
4. Export the ledger as CSV for accounting software. Compare billed fees, receipts, refunds and outstanding balances. Investigate any mismatch before importing. Reports uses Nairobi dates, Excel worksheets and browser Print to PDF. Retained chat counts cover up to 100 messages per trip. Delays come from staff entries. Older cleared incidents without a recorded count cannot be recovered.
5. Reports supports opt-in weekly and monthly summaries. Monday and the first of the month at 07:00 Nairobi time cover the previous complete period. Only the current verified administrator can receive a summary. Use Resend or configure REPORT_MAIL_URL and REPORT_MAIL_TOKEN for a custom webhook. The HTTPS receiver must accept JSON fields id, to, subject, text and until, and deduplicate by Idempotency-Key. Never put tokens in the app. Without a configured sender, the job does nothing. Monitor failed submissions. Provider acceptance cannot establish inbox delivery.

## Settlement boundary

Manual entry and the trusted settlement inbox share the school ledger. This is separate from the legacy Safiri subscription checkout. Never forward a public callback directly into the inbox. Configure an isolated server adapter per merchant and verify the final transaction with the provider first. Determine schoolId from the registered merchant, not a payer-supplied school. The adapter needs server-only access. Do not place API keys or personal data in test events.

After verification create a new verified_transport_settlements document containing status verified, schoolId, invoice ID in invoice, kind payment or refund, channel mpesa or bank, a unique statement reference and a positive whole KES amount. Refunds require the original ledger entry ID in original. A repeated reference with the same details reuses the receipt. Review mismatches and overpayments under status review. Correct a reviewed event in the source and submit a new document. See [provider setup](provider-setup.md) for hosted checkout, bank CSV matching and report email.

## Platform oversight

Open the dashboard with /#platform using the verified platform owner. School reviews reuse the existing certificate workflow. The overview shows counts, subscription revenue and a recent notification sample. It excludes individual students. Choose pilot, small, standard or large after checking student and bus counts. Enter actual monthly SMS, maps, hosting, maintenance and support costs to compare unit costs. Pricing and fleet bands need school interviews. No automatic charges apply.

Schools without a plan retain pilot access. First settings save activates 30 trial days. Grace defaults to 14 days. Renewal requests do not extend a term until the platform owner records a confirmed payment and the first-term discount. Renewals extend the later of current expiry or payment time. Expiry and suspension restrict imports, driver linking, invoicing, cost entry and new dispatches. Existing trips, alerts, handovers and guardian access stay available. The finance switch controls school and parent finance views. Check the operational impact before activating a plan.

## Verification

Run node --test in functions, the root Firestore emulator suite and the dashboard tests and smoke checks. Verify the two-school scenario with a delayed payment, repeated receipt, competing instalments, refund, changed email, denied direct writes and suspension during an active journey. Test a modest pilot before expanding. Dashboard reads have a 2,000 row limit per collection and platform oversight supports 200 reviews. Provider sandbox credentials, real mail delivery, signed mobile builds, and production rollout are separate steps.
