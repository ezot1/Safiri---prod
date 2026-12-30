# School payment and email connections

The mobile apps use a hosted Pesapal checkout. Safiri never asks for an M-Pesa PIN, bank login or card number. Only methods enabled for the school's merchant account appear. A card payment and a direct bank transfer are different ledger channels. The older Daraja subscription flow remains independent.

## Staging

1. Use a separate Firebase project with the named Firestore database, existing rules, App Check and approved test schools. Prepare two fictitious parents and an unpaid KES invoice. No provider credentials belong in source control, app configuration, console screenshots or chat.
2. Create server secrets SAFIRI_PESAPAL_JSON and REPORT_MAIL_TOKEN using Firebase Secret Manager. Use an empty JSON object for unconfigured checkout. Bind the checkout secret only to transportCheckout, transportNotification and transportReturn. The email token belongs only to schoolSummaries. Deploy these staging functions plus transportSettlement, schoolTrips and schoolFleet and record the returned HTTPS URLs.
3. Register transportNotification as the merchant's [Pesapal IPN endpoint](https://developer.pesapal.com/guides/ipn/). Set callback to the public transportReturn URL. Configure a separate object per school UID in SAFIRI_PESAPAL_JSON, then redeploy functions using the updated secret.

```json
{
  "SCHOOL_UID": {
    "mode": "sandbox",
    "consumerKey": "TEST_KEY",
    "consumerSecret": "TEST_SECRET",
    "ipnId": "REPLACE_WITH_IPN_UUID",
    "callback": "https://YOUR_STAGING_RETURN_URL"
  }
}
```

4. In Transport fees and receipts, enter an instalment and select Open test checkout. Use [Pesapal test payments](https://developer.pesapal.com/start/quickstart/). Reopen receipts after the callback. Check fee_checkouts for testComplete. Sandbox success must never post a receipt. Repeat a notification and test a different school, altered amount, pending transaction and denied direct writes.
5. For live service, each school needs an approved merchant account, confirmed settlement destination, production keys, IPN registration and callback URL. Both mode live and SAFIRI_ENABLE_LIVE=yes are required. Verify provider method labels and confirmation formats first. Do not switch an existing key while orders are outstanding. Review outstanding created, submitted and review states against the merchant statement before accepting another payment. Reversals and unknown methods require manual review. Refund entries document confirmed refunds and do not initiate payouts.
6. For direct bank transfers, first record confirmed bank receipts in Finance. Prepare a CSV containing only reference, amount and currency. Amounts are signed whole KES. Preview matches, inspect exceptions, then confirm exact matches. No bank credentials or raw CSV are uploaded. An API feed from a specific bank is outside this flow.

## Scheduled email

Verify the sending domain in [Resend](https://resend.com/docs/api-reference/emails/send-email). Use a sending-only key scoped to that domain for REPORT_MAIL_TOKEN. Set REPORT_MAIL_MODE=resend and REPORT_FROM to a single verified sender address in the function environment. Redeploy schoolSummaries. The earlier HTTPS webhook remains available under REPORT_MAIL_MODE=webhook with REPORT_MAIL_URL and its own bearer token.

Under Reports, the verified school owner can select weekly, monthly or off. Use an opted-in staging account for a delivery test. Check the acceptedId on report_schedules against the email provider log. Acceptance is not proof of inbox delivery. No real payment or message is needed to run the automated tests.

### Safiri production sender

For project `gen-lang-client-0802338314`, set these two entries in the ignored file `functions/.env.gen-lang-client-0802338314`. Preserve any other entries.

```dotenv
REPORT_MAIL_MODE=resend
REPORT_FROM=reports@safiri.veritasglobaladvisory.org
```

Keep `REPORT_MAIL_TOKEN` in Google Secret Manager. The verified sending domain is `safiri.veritasglobaladvisory.org`. Use a Resend key restricted to sending for that domain. Leave the website, incoming mail and other senders unchanged.

After changing the sender or rotating the key, run this from the repository root with the functions dependencies installed.

```sh
firebase deploy --only functions:schoolSummaries --project gen-lang-client-0802338314
```

Confirm that `firebase-schedule-schoolSummaries-europe-west1` is enabled in Cloud Scheduler with `0 7 * * *` and `Africa/Nairobi`. The daily job checks which summaries are due. Weekly summaries cover the previous week on Monday. Monthly summaries cover the previous month on the first. The separate `schoolFleet` callable handles administrator preferences. Review its other operations before deploying changes to it.

## Verification

Run the functions test suite and Firestore emulator with fake HTTP responses. The emulator exercises duplicate notifications through the production code path with no external network calls. The dashboard tests cover exact matches, duplicate statement lines, foreign currency and incorrect amounts. Test physical devices and real provider sandboxes separately before deployment.
