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
const FCM_BATCH_SIZE = 500;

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
    const alert = event.data?.data();
    const message = createActiveAlertMessage(event.params.alertId, alert);
    if (!message) return;

    const tokenSnapshot = await database.collectionGroup("device_tokens").get();
    const tokenReferences = new Map();
    for (const tokenDocument of tokenSnapshot.docs) {
      const token = tokenDocument.get("token");
      if (typeof token !== "string" || token.length === 0) continue;
      const references = tokenReferences.get(token) ?? [];
      references.push(tokenDocument.ref);
      tokenReferences.set(token, references);
    }

    const tokens = [...tokenReferences.keys()];
    if (tokens.length === 0) {
      logger.info("No registered devices for active bus alert", {
        alertId: event.params.alertId,
      });
    }

    const failedTokenReferences = [];
    let hasTransientFailure = false;
    for (let offset = 0; offset < tokens.length; offset += FCM_BATCH_SIZE) {
      const batchTokens = tokens.slice(offset, offset + FCM_BATCH_SIZE);
      const response = await getMessaging().sendEachForMulticast({
        tokens: batchTokens,
        ...message,
      });

      response.responses.forEach((result, index) => {
        if (result.success) return;
        const code = result.error?.code;
        if (
          code === "messaging/registration-token-not-registered" ||
          code === "messaging/invalid-registration-token"
        ) {
          failedTokenReferences.push(...tokenReferences.get(batchTokens[index]));
        } else {
          hasTransientFailure = true;
          logger.error("FCM delivery failed for an active bus alert", {
            alertId: event.params.alertId,
            errorCode: code ?? "unknown",
          });
        }
      });
    }

    for (
      let offset = 0;
      offset < failedTokenReferences.length;
      offset += FCM_BATCH_SIZE
    ) {
      const batch = database.batch();
      failedTokenReferences
        .slice(offset, offset + FCM_BATCH_SIZE)
        .forEach((reference) => batch.delete(reference));
      await batch.commit();
    }

    if (
      process.env.SMS_WEBHOOK_URL?.trim() ||
      process.env.WHATSAPP_WEBHOOK_URL?.trim()
    ) {
      const parentsSnap = await database
        .collection("users")
        .where("role", "==", "PARENT")
        .get();
      const alertText = formatTransitBridgeMessage({
        eventType: "BUS_ALERT",
        busPlate: alert?.busPlate,
        alertTitle: alert?.title,
        detail: alert?.detail,
      });
      for (const parentDoc of parentsSnap.docs) {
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

    if (hasTransientFailure) {
      throw new Error("One or more active bus alert notifications could not be delivered.");
    }

    logger.info("Delivered active bus alert notification", {
      alertId: event.params.alertId,
      deviceCount: tokens.length,
      invalidTokenCount: failedTokenReferences.length,
    });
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
        const tokenDocs = await database
          .collection("users")
          .doc(parentUid)
          .collection("device_tokens")
          .get();
        const tokens = tokenDocs.docs
          .map((doc) => doc.get("token"))
          .filter((token) => typeof token === "string" && token.length > 0);
        if (tokens.length > 0) {
          await getMessaging().sendEachForMulticast({
            tokens: tokens.slice(0, FCM_BATCH_SIZE),
            notification: {
              title: "Safiri transit update",
              body: "Student boarding status updated. Open Safiri for details.",
            },
            data: {
              type: "student_status",
              studentId: event.params.studentId,
              status: after.status,
            },
            android: {
              priority: "high",
              notification: {
                channelId: "safiri_boarding_alerts",
                tag: `student_${event.params.studentId}`,
              },
            },
          });
        }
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
