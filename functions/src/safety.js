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
    region: "europe-west1",
    maxInstances: 10,
    retry: false,
  },
  async (event) => {
    // Retries must not revive a resolved emergency.
    const current = await event.data.ref.get();
    const alert = current.data();
    const message = createActiveAlertMessage(event.params.alertId, alert);
    if (!message) return;

    const { audience, parents } = await recipients(database, alert);
    const { sent: devices, failed } = await deliver(database, getMessaging(), audience, message.data);
    if (failed) logger.error("Alert push failures", { failed });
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
    region: "europe-west1",
    maxInstances: 10,
    retry: false,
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
    const parentDoc = await database.collection("users").doc(parentUid).get();
    if (!parentDoc.exists || parentDoc.get("role") !== "PARENT") return;
    const channel = normalizeChannel(parentDoc.get("notificationChannel"));
    const parentPhone = parentDoc.get("phone") || current.get("parentPhone");
    if (channel === "PUSH" || channel === "ALL") {
      const result = await deliver(database, getMessaging(), [parentUid], {
        type: "student_status", eventId: event.id,
      });
      if (result.failed) logger.error("Student push failures", { failed: result.failed });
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

const { onCall, HttpsError } = require("firebase-functions/v2/https");
exports.staffAccess = onCall(
  { region: "us-central1", enforceAppCheck: true, maxInstances: 5 },
  require("./staff-access")(database, {
    auth: require("firebase-admin/auth").getAuth(),
    stamp: () => require("firebase-admin/firestore").FieldValue.serverTimestamp(),
    HttpsError,
  }),
);

exports.schoolIdentity = onCall(
  { region: "us-central1", enforceAppCheck: true, maxInstances: 5 },
  require("./school-identity")(database, {
    auth: require("firebase-admin/auth").getAuth(),
    stamp: () => require("firebase-admin/firestore").FieldValue.serverTimestamp(),
    HttpsError,
  }),
);

exports.schoolFleet = onCall(
  { region: "us-central1", enforceAppCheck: true, maxInstances: 5 },
  require("./fleet")(database, {
    auth: require("firebase-admin/auth").getAuth(),
    stamp: () => require("firebase-admin/firestore").FieldValue.serverTimestamp(),
    HttpsError,
  }),
);

exports.schoolTrips = onCall(
  { region:"us-central1", enforceAppCheck:true, maxInstances:10 },
  require("./school-trips").handler(database,{
    auth:require("firebase-admin/auth").getAuth(), HttpsError
  })
);
const {deliverTrip,deadlines}=require("./trip-delivery");
exports.tripAlert = onDocumentCreated({
  document:"trip_notifications/{notification}",database:DATABASE_ID,region:"europe-west1",
  maxInstances:10,retry:true
},event=>deliverTrip(database,getMessaging(),event.data.ref));
exports.checkHandovers = require("firebase-functions/v2/scheduler").onSchedule({
  schedule:"* * * * *",region:"europe-west1",maxInstances:1
},async()=>deadlines(database));

exports.trackerPosition = onCall(
  { region:"us-central1", enforceAppCheck:true, maxInstances:10 },
  require("./school-trips").tracker(database,{
    auth:require("firebase-admin/auth").getAuth(), HttpsError
  })
);

exports.transportSettlement=onDocumentCreated({
  document:"verified_transport_settlements/{event}",database:DATABASE_ID,region:"europe-west1",
  retry:true,maxInstances:5
},event=>require("./settlements").settle(database,event.data.ref));

exports.schoolSummaries=require("firebase-functions/v2/scheduler").onSchedule({
  secrets:["REPORT_MAIL_TOKEN"],schedule:"0 7 * * *",timeZone:"Africa/Nairobi",region:"europe-west1",maxInstances:1
},async()=>require("./report-mail").scheduled(database,require("firebase-admin/auth").getAuth()));

exports.transportCheckout=onCall({
  secrets:["SAFIRI_PESAPAL_JSON"],region:"us-central1",enforceAppCheck:true,maxInstances:5
},require("./school-trips").handler(database,{
  auth:require("firebase-admin/auth").getAuth(),HttpsError,payments:process.env
}));

exports.transportNotification=require("firebase-functions/v2/https").onRequest({
  secrets:["SAFIRI_PESAPAL_JSON"],region:"us-central1",maxInstances:5
},async(req,res)=>{
  if(!["GET","POST"].includes(req.method))return res.sendStatus(405);
  const {OrderTrackingId:id,OrderMerchantReference:ref,OrderNotificationType:type}=
    (req.method==="GET"?req.query:req.body)||{};
  if(type!=="IPNCHANGE")return res.sendStatus(400);
  try{
    await require("./checkout").verify(database,ref,id,process.env);
    return res.status(200).json({orderTrackingId:id,orderMerchantReference:ref,orderNotificationType:type,status:200});
  }catch{return res.status(500).json({status:500});}
});

exports.transportReturn=require("firebase-functions/v2/https").onRequest({
  secrets:["SAFIRI_PESAPAL_JSON"],region:"us-central1",maxInstances:5
},async(req,res)=>{
  res.set("Cache-Control","no-store");
  res.set("Referrer-Policy","no-referrer");
  if(req.method!=="GET")return res.sendStatus(405);
  const {OrderTrackingId:id,OrderMerchantReference:ref}=req.query;
  try{
    await require("./checkout").verify(database,ref,id,process.env);
    return res.type("text/plain").send("Return to Safiri and reopen receipts to check your balance. A test checkout leaves the balance unchanged.");
  }catch{
    return res.status(503).type("text/plain").send("Payment status unavailable. Check Safiri receipts or contact your school before retrying.");
  }
});
