const { getApp, initializeApp, getApps } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");
const { getMessaging } = require("firebase-admin/messaging");
const {
  onDocumentCreated,
  onDocumentUpdated,
} = require("firebase-functions/v2/firestore");
const logger = require("firebase-functions/logger");
const { createActiveAlertMessage } = require("./alert-message");
const {
  dispatchParentChannelBridge,
  formatTransitBridgeMessage,
  normalizeChannel,
  shouldDeliverViaSms,
  shouldDeliverViaWhatsapp,
} = require("./notification-bridge");
const {
  mpesaPaymentCallback,
  refreshSubscriptionPayment,
  startSubscriptionPayment,
  updateSubscriptionExpiry,
} = require("./subscription-payments");

const DATABASE_ID =
  "ai-studio-android-safiri-50dfd15d-a4b4-46df-a41c-15b322f89f7e";
const { recipients, deliver } = require("./route-delivery");

if (getApps().length === 0) {
  initializeApp();
}
const database = getFirestore(getApp(), DATABASE_ID);

exports.notifyOnActiveAlert = onDocumentCreated(
  {
    document: "alerts/{alertId}",
    database: DATABASE_ID,
    region: "us-central1",
    maxInstances: 10,
    retry: true,
  },
  async (event) => {
    // Retries must not revive a resolved emergency.
    const current = await event.data.ref.get();
    const alert = current.data();
    const message = createActiveAlertMessage(event.params.alertId, alert);
    if (!message) return;

    const { audience, parents } = await recipients(database, alert);
    const devices = await deliver(database, getMessaging(), audience, message.data);
    if (!devices) logger.warn("No registered recipients for alert", { alertId: event.params.alertId });

    if (
      process.env.SMS_WEBHOOK_URL?.trim() ||
      process.env.WHATSAPP_WEBHOOK_URL?.trim()
    ) {
      const alertText = formatTransitBridgeMessage({
        eventType: "BUS_ALERT",
        busPlate: alert?.busPlate,
        alertTitle: alert?.title,
        detail: alert?.detail,
      });
      for (const uid of parents) {
        const parentDoc = await database.collection("users").doc(uid).get();
        if (!parentDoc.exists || parentDoc.get("role") !== "PARENT") continue;
        const parentData = parentDoc.data();
        const channel = normalizeChannel(parentData.notificationChannel);
        if (!shouldDeliverViaSms(channel) && !shouldDeliverViaWhatsapp(channel)) {
          continue;
        }
        await dispatchParentChannelBridge({
          phone: parentData.phone,
          channel,
          message: alertText,
          metadata: {
            type: "bus_alert",
            alertId: event.params.alertId,
          },
          logger,
        });
      }
    }

    logger.info("Alert dispatch attempted", { alertId: event.params.alertId, devices });
  },
);

exports.notifyParentOnStudentStatusChange = onDocumentUpdated(
  {
    document: "students/{studentId}",
    database: DATABASE_ID,
    region: "us-central1",
    maxInstances: 10,
    retry: true,
  },
  async (event) => {
    const before = event.data?.before?.data();
    const after = event.data?.after?.data();
    if (!before || !after) return;
    if (before.status === after.status) return;
    if (!["BOARDED", "DROPPED_OFF", "ABSENT"].includes(after.status)) return;

    const parentUid = typeof after.parentUid === "string" ? after.parentUid : "";
    // Skip stale retries after a change of guardian or boarding status.
    if (!parentUid || parentUid.includes("/")) return;
    const current = await event.data.after.ref.get();
    if (!current.exists || current.get("parentUid") !== parentUid || current.get("status") !== after.status) return;
    let channel = "PUSH";
    let parentPhone = after.parentPhone;

    if (parentUid) {
      const parentDoc = await database.collection("users").doc(parentUid).get();
      if (parentDoc.exists) {
        const parentProfile = parentDoc.data();
        channel = normalizeChannel(parentProfile?.notificationChannel);
        if (!parentPhone && parentProfile?.phone) {
          parentPhone = parentProfile.phone;
        }
      }

      if (channel === "PUSH" || channel === "ALL") {
        await deliver(database, getMessaging(), [parentUid], {
          type: "student_status", eventId: event.id,
        });
      }
    }

    if (shouldDeliverViaSms(channel) || shouldDeliverViaWhatsapp(channel)) {
      const bridgeBody = formatTransitBridgeMessage({
        eventType: after.status,
        studentName: after.name,
        busPlate: after.assignedBusPlate,
        pickupStop: after.pickupStop,
        dropoffStop: after.dropoffStop,
        boardedTime: after.boardedTime,
      });
      await dispatchParentChannelBridge({
        phone: parentPhone,
        channel,
        message: bridgeBody,
        metadata: {
          type: "student_status",
          studentId: event.params.studentId,
          status: after.status,
        },
        logger,
      });
    }
  },
);

exports.mpesaPaymentCallback = mpesaPaymentCallback;
exports.refreshSubscriptionPayment = refreshSubscriptionPayment;
exports.startSubscriptionPayment = startSubscriptionPayment;
exports.updateSubscriptionExpiry = updateSubscriptionExpiry;

const { onCall, HttpsError } = require("firebase-functions/v2/https");
exports.staffAccess = onCall(
  { region: "us-central1", enforceAppCheck: true, maxInstances: 5 },
  require("./staff-access")(database, {
    auth: require("firebase-admin/auth").getAuth(),
    stamp: () => require("firebase-admin/firestore").FieldValue.serverTimestamp(),
    HttpsError,
  }),
);
