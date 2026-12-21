const VALID_CHANNELS = new Set(["PUSH", "SMS", "WHATSAPP", "ALL"]);

function normalizeChannel(channel) {
  if (typeof channel !== "string") return "PUSH";
  const upper = channel.trim().toUpperCase();
  return VALID_CHANNELS.has(upper) ? upper : "PUSH";
}

function shouldDeliverViaSms(channel) {
  const normalized = normalizeChannel(channel);
  return normalized === "SMS" || normalized === "ALL";
}

function shouldDeliverViaWhatsapp(channel) {
  const normalized = normalizeChannel(channel);
  return normalized === "WHATSAPP" || normalized === "ALL";
}

function normalizeParentPhoneE164(phone) {
  if (typeof phone !== "string") return null;
  const trimmed = phone.trim();
  if (!trimmed) return null;

  const hasPlus = trimmed.startsWith("+");
  const digits = trimmed.replace(/\D/g, "");
  if (digits.length < 9 || digits.length > 15) return null;

  if (hasPlus) {
    return `+${digits}`;
  }
  if (digits.startsWith("254") && digits.length === 12) {
    return `+${digits}`;
  }
  if (digits.startsWith("0") && digits.length === 10) {
    return `+254${digits.slice(1)}`;
  }
  if ((digits.startsWith("7") || digits.startsWith("1")) && digits.length === 9) {
    return `+254${digits}`;
  }
  return `+${digits}`;
}

function sanitizeInlineText(value, fallback = "") {
  if (typeof value !== "string") return fallback;
  const cleaned = value.replace(/[\r\n]+/g, " ").trim();
  return cleaned.length > 0 ? cleaned : fallback;
}

function formatTransitBridgeMessage(event) {
  if (!event || typeof event !== "object") {
    return "Safiri Transit Update: Open the Safiri app for details.";
  }

  const eventType = sanitizeInlineText(event.eventType, "TRANSIT_UPDATE").toUpperCase();
  const studentName = sanitizeInlineText(event.studentName, "Your child");
  const busPlate = sanitizeInlineText(event.busPlate, "Assigned shuttle");
  const pickupStop = sanitizeInlineText(event.pickupStop, "assigned stop");
  const dropoffStop = sanitizeInlineText(event.dropoffStop, "school");
  const boardedTime = sanitizeInlineText(event.boardedTime, "");

  switch (eventType) {
    case "BOARDED": {
      const timePart = boardedTime ? ` at ${boardedTime}` : "";
      return `Safiri Update: ${studentName} has boarded bus ${busPlate} (${pickupStop})${timePart}.`;
    }
    case "DROPPED_OFF":
      return `Safiri Update: ${studentName} arrived safely at ${dropoffStop} via bus ${busPlate}.`;
    case "ABSENT":
      return `Safiri Update: ${studentName} has been marked ABSENT for bus ${busPlate}.`;
    case "BUS_ALERT":
      // Fleet broadcasts reach all opted-in parents, including those on other routes.
      return "Safiri bus alert: Open Safiri for details.";
    default:
      return `Safiri Update (${busPlate}): Open Safiri for live shuttle progress.`;
  }
}

function buildBridgeDispatchPayload({
  phone,
  channel,
  message,
  senderId = "SAFIRI",
  metadata = {},
}) {
  const normalizedPhone = normalizeParentPhoneE164(phone);
  const normalizedChannel = normalizeChannel(channel);
  const body = sanitizeInlineText(message);
  if (!normalizedPhone || !body) return null;

  return {
    to: normalizedPhone,
    channel: normalizedChannel,
    senderId: sanitizeInlineText(senderId, "SAFIRI"),
    body,
    metadata,
  };
}

async function postBridgeWebhook({
  url,
  token,
  payload,
  fetchImpl,
  channelTag,
  logger,
}) {
  const endpoint = URL.canParse(url) ? new URL(url) : null;
  if (endpoint?.protocol !== "https:" || endpoint.username || endpoint.password) {
    logger?.error?.("Invalid bridge HTTPS endpoint", { channel: channelTag });
    return { delivered: false, skipped: true };
  }
  const headers = { "Content-Type": "application/json" };
  if (typeof token === "string" && token.trim().length > 0) {
    headers.Authorization = `Bearer ${token.trim()}`;
  }

  const response = await fetchImpl(url, {
    method: "POST",
    redirect: "error",
    signal: AbortSignal.timeout(15_000),
    headers,
    body: JSON.stringify(payload),
  });

  if (!response.ok) {
    logger?.error?.("Bridge webhook rejected delivery", {
      channel: channelTag,
      status: response.status,
    });
    return { delivered: false, skipped: false, status: response.status };
  }

  logger?.info?.("Bridge notification dispatched", {
    channel: channelTag,
    status: response.status,
  });
  return { delivered: true, skipped: false, status: response.status };
}

async function dispatchParentChannelBridge({
  phone,
  channel,
  message,
  metadata = {},
  env = process.env,
  fetchImpl = globalThis.fetch,
  logger = console,
}) {
  const normalizedChannel = normalizeChannel(channel);
  const results = { sms: null, whatsapp: null };

  const needsSms = shouldDeliverViaSms(normalizedChannel);
  const needsWhatsapp = shouldDeliverViaWhatsapp(normalizedChannel);
  if (!needsSms && !needsWhatsapp) {
    return results;
  }

  const payload = buildBridgeDispatchPayload({
    phone,
    channel: normalizedChannel,
    message,
    senderId: env?.SMS_SENDER_ID || "SAFIRI",
    metadata,
  });

  if (!payload || typeof fetchImpl !== "function") {
    logger?.info?.("Skipping parent bridge dispatch due to missing recipient or fetch", {
      channel: normalizedChannel,
      hasRecipient: Boolean(payload),
    });
    return results;
  }

  if (needsSms) {
    const smsUrl = env?.SMS_WEBHOOK_URL?.trim();
    if (!smsUrl) {
      logger?.info?.("SMS bridge skipped because SMS_WEBHOOK_URL is not configured", {
        channel: "SMS",
      });
      results.sms = { delivered: false, skipped: true };
    } else {
      results.sms = await postBridgeWebhook({
        url: smsUrl,
        token: env?.SMS_WEBHOOK_TOKEN,
        payload: { ...payload, transport: "SMS" },
        fetchImpl,
        channelTag: "SMS",
        logger,
      });
    }
  }

  if (needsWhatsapp) {
    const waUrl = env?.WHATSAPP_WEBHOOK_URL?.trim();
    if (!waUrl) {
      logger?.info?.(
        "WhatsApp bridge skipped because WHATSAPP_WEBHOOK_URL is not configured",
        { channel: "WHATSAPP" }
      );
      results.whatsapp = { delivered: false, skipped: true };
    } else {
      results.whatsapp = await postBridgeWebhook({
        url: waUrl,
        token: env?.WHATSAPP_WEBHOOK_TOKEN,
        payload: {
          ...payload,
          transport: "WHATSAPP",
          whatsappNumber: payload.to.replace(/^\+/, ""),
        },
        fetchImpl,
        channelTag: "WHATSAPP",
        logger,
      });
    }
  }

  return results;
}

module.exports = {
  VALID_CHANNELS,
  normalizeChannel,
  shouldDeliverViaSms,
  shouldDeliverViaWhatsapp,
  normalizeParentPhoneE164,
  formatTransitBridgeMessage,
  buildBridgeDispatchPayload,
  dispatchParentChannelBridge,
};
