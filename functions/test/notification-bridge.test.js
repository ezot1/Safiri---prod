const test = require("node:test");
const assert = require("node:assert/strict");
const {
  normalizeChannel,
  normalizeParentPhoneE164,
  formatTransitBridgeMessage,
  buildBridgeDispatchPayload,
  dispatchParentChannelBridge,
  shouldDeliverViaSms,
  shouldDeliverViaWhatsapp,
} = require("../src/notification-bridge");

test("normalizeParentPhoneE164 converts Kenyan local and short formats", () => {
  assert.equal(normalizeParentPhoneE164("0712 345 678"), "+254712345678");
  assert.equal(normalizeParentPhoneE164("0112345678"), "+254112345678");
  assert.equal(normalizeParentPhoneE164("712345678"), "+254712345678");
  assert.equal(normalizeParentPhoneE164("254712345678"), "+254712345678");
  assert.equal(normalizeParentPhoneE164("+254712345678"), "+254712345678");
  assert.equal(normalizeParentPhoneE164("123"), null);
});

test("channel flags route SMS, WHATSAPP, PUSH, and ALL properly", () => {
  assert.equal(normalizeChannel("whatsapp"), "WHATSAPP");
  assert.equal(normalizeChannel("invalid"), "PUSH");
  assert.equal(shouldDeliverViaSms("PUSH"), false);
  assert.equal(shouldDeliverViaWhatsapp("PUSH"), false);
  assert.equal(shouldDeliverViaSms("SMS"), true);
  assert.equal(shouldDeliverViaWhatsapp("SMS"), false);
  assert.equal(shouldDeliverViaSms("WHATSAPP"), false);
  assert.equal(shouldDeliverViaWhatsapp("WHATSAPP"), true);
  assert.equal(shouldDeliverViaSms("ALL"), true);
  assert.equal(shouldDeliverViaWhatsapp("ALL"), true);
});

test("formatTransitBridgeMessage formats boarding and bus alert templates cleanly", () => {
  const boarded = formatTransitBridgeMessage({
    eventType: "BOARDED",
    studentName: "Brian Kamau",
    busPlate: "KDE 732X",
    pickupStop: "Kilimani Gate",
    boardedTime: "7:12 AM",
  });
  assert.match(boarded, /Brian Kamau/);
  assert.match(boarded, /KDE 732X/);
  assert.match(boarded, /Kilimani Gate/);
  assert.match(boarded, /7:12 AM/);

  const alert = formatTransitBridgeMessage({
    eventType: "BUS_ALERT",
    busPlate: "KDE 732X",
    alertTitle: "Heavy Rain Delay",
    detail: "Expect 10 minute delay on Ngong Rd.",
  });
  assert.equal(alert, "Safiri bus alert: Open Safiri for details.");
});

test("dispatchParentChannelBridge sends webhook requests for ALL and skips unconfigured webhooks", async () => {
  const calls = [];
  const fakeFetch = async (url, options) => {
    calls.push({ url, options });
    return { ok: true, status: 202 };
  };

  const payload = buildBridgeDispatchPayload({
    phone: "0712345678",
    channel: "ALL",
    message: "Safiri Update: Brian has boarded.",
    senderId: "SAFIRI",
  });
  assert.equal(payload.to, "+254712345678");

  const delivered = await dispatchParentChannelBridge({
    phone: "0712345678",
    channel: "ALL",
    message: "Safiri Update: Brian has boarded.",
    env: {
      SMS_SENDER_ID: "SAFIRI",
      SMS_WEBHOOK_URL: "https://bridge.example.org/sms",
      SMS_WEBHOOK_TOKEN: "sms-secret",
      WHATSAPP_WEBHOOK_URL: "https://bridge.example.org/whatsapp",
      WHATSAPP_WEBHOOK_TOKEN: "wa-secret",
    },
    fetchImpl: fakeFetch,
    logger: { info: () => {}, error: () => {} },
  });

  assert.equal(delivered.sms.delivered, true);
  assert.equal(delivered.whatsapp.delivered, true);
  assert.equal(calls.length, 2);
  for (const { options } of calls) {
    assert.equal(options.redirect, "error");
    assert.ok(options.signal instanceof AbortSignal);
  }
  assert.equal(calls[0].url, "https://bridge.example.org/sms");
  assert.equal(calls[1].url, "https://bridge.example.org/whatsapp");

  const skipped = await dispatchParentChannelBridge({
    phone: "0712345678",
    channel: "WHATSAPP",
    message: "Test",
    env: {},
    fetchImpl: fakeFetch,
    logger: { info: () => {}, error: () => {} },
  });
  assert.equal(skipped.whatsapp.skipped, true);
  assert.equal(calls.length, 2);
});

test("unsafe SMS endpoints are skipped without blocking secure WhatsApp delivery", async () => {
  for (const url of ["http://example.org", "invalid", "https://user:pass@example.org"]) {
    const result = await dispatchParentChannelBridge({
      phone: "0712345678",
      channel: "ALL",
      message: "Test",
      env: { SMS_WEBHOOK_URL: url, WHATSAPP_WEBHOOK_URL: "https://example.org/wa" },
      fetchImpl: async (target) => {
        assert.equal(target, "https://example.org/wa");
        return { ok: true, status: 200 };
      },
      logger: {},
    });
    assert.equal(result.sms.skipped, true);
    assert.equal(result.whatsapp.delivered, true);
  }
});
