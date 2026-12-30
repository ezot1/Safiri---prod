const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

const serverTimestamp = () => new Date(Date.now() - 1000);

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const PARENT_ALICE = "parent_alice_1";
const PARENT_BOB = "parent_bob_2";
const DRIVER_ERICK = "driver_erick_1";
const DRIVER_JOHN = "driver_john_2";
const ADMIN_CHIEF = "admin_chief_1";
const ADMIN_EMAIL = "info@veritasglobaladvisory.org";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const db = ctx.firestore();
      await db.collection("admins").doc(ADMIN_CHIEF).set({
        uid: ADMIN_CHIEF,
        email: ADMIN_EMAIL,
        createdAt: serverTimestamp(),
      });
      await db.collection("drivers").doc(DRIVER_ERICK).set({
        uid: DRIVER_ERICK,
        name: "Erick Mwangi",
        busPlate: "KDE 732X",
        yearsExperience: 6,
        onTimePct: 96,
        active: true,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      });
      await db.collection("drivers").doc(DRIVER_JOHN).set({
        uid: DRIVER_JOHN,
        name: "John Kiprop",
        busPlate: "KDE 119A",
        yearsExperience: 4,
        onTimePct: 92,
        active: true,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      });
      await db.collection("subscriptions").doc("main").set({
        status: "ACTIVE",
        planName: "Safiri Fleet Enterprise Tier",
        monthlyAmountKsh: 15000,
        currentPeriodEnd: new Date(Date.now() + 30 * 24 * 60 * 60 * 1000),
        updatedAt: serverTimestamp(),
      });
    });
  }
});

// --- 1. UNAUTHENTICATED SECURITY BOUNDS ---

test("Unauthenticated caller cannot read or list any protected collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(PARENT_ALICE).get());
  await assertFails(unauthDb.collection("students").where("parentUid", "==", PARENT_ALICE).get());
  await assertFails(unauthDb.collection("interportal_messages").where("senderUid", "==", PARENT_ALICE).get());
  await assertFails(unauthDb.collection("alerts").where("status", "==", "Ongoing").get());
  await assertFails(unauthDb.collection("community_incidents").where("isActive", "==", true).get());
  await assertFails(unauthDb.collection("fleet_buses").where("status", "==", "On Time").get());
});

// --- 2. USER PROFILE, PII ISOLATION & PRIVILEGE ESCALATION ---

test("Parent can create own PARENT profile, but cannot self-assign ADMIN or DRIVER role", async () => {
  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE, {
    email: "alice@safiri.co.ke",
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(PARENT_ALICE).set({
      userId: PARENT_ALICE,
      email: "alice@safiri.co.ke",
      displayName: "Alice Kamau",
      role: "PARENT",
      phone: "0712345678",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );

  const bobDb = testEnv.authenticatedContext(PARENT_BOB, {
    email: "bob@safiri.co.ke",
    email_verified: true,
  }).firestore();

  // Attempt privilege escalation to ADMIN or DRIVER
  await assertFails(
    bobDb.collection("users").doc(PARENT_BOB).set({
      userId: PARENT_BOB,
      email: "bob@safiri.co.ke",
      displayName: "Bob Escalator",
      role: "ADMIN",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(PARENT_BOB).set({
      userId: PARENT_BOB,
      email: "bob@safiri.co.ke",
      displayName: "Bob Driver",
      role: "DRIVER",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
});

test("Device messaging tokens are owner-write-only and cannot be read by clients", async () => {
  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE).firestore();
  const aliceToken = aliceDb
    .collection("users")
    .doc(PARENT_ALICE)
    .collection("device_tokens")
    .doc("token_hash_1");
  const tokenData = {
    token: "fcm-device-token",
    platform: "android",
    updatedAt: serverTimestamp(),
  };

  await assertSucceeds(aliceToken.set(tokenData));
  await assertFails(aliceToken.get());
  await assertFails(
    aliceToken.update({
      platform: "ios",
      updatedAt: serverTimestamp(),
    })
  );
  await assertSucceeds(
    aliceToken.update({
      updatedAt: serverTimestamp(),
    })
  );

  const bobToken = testEnv
    .authenticatedContext(PARENT_BOB)
    .firestore()
    .collection("users")
    .doc(PARENT_ALICE)
    .collection("device_tokens")
    .doc("token_hash_1");
  await assertFails(bobToken.get());
  await assertFails(bobToken.delete());
  await assertSucceeds(aliceToken.delete());
});

test("Inactive subscriptions gate fleet data but leave admin billing readable", async () => {
  const alert = {
    authorUid: ADMIN_CHIEF,
    title: "Test alert",
    detail: "Subscription gate test",
    severity: "INFO",
    status: "Ongoing",
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  };
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("subscriptions").doc("main").update({
      status: "INACTIVE",
    });
    await db.collection("subscriptions").doc("main")
      .collection("invoices").doc("invoice_1").set({
        status: "PENDING",
        amountKsh: 15000,
        currency: "KES",
      });
    await db.collection("alerts").doc("alert_subscription_gate").set(alert);
  });

  const parentDb = testEnv.authenticatedContext(PARENT_ALICE).firestore();
  await assertSucceeds(
    parentDb.collection("subscriptions").doc("main").get()
  );
  await assertFails(
    parentDb.collection("students").where("parentUid", "==", PARENT_ALICE).get()
  );
  await assertFails(
    parentDb.collection("alerts").where("status", "==", "Ongoing").get()
  );
  await assertFails(
    parentDb.collection("subscriptions").doc("main").update({
      status: "ACTIVE",
    })
  );

  const adminDb = testEnv.authenticatedContext(ADMIN_CHIEF).firestore();
  await assertSucceeds(
    adminDb.collection("subscriptions").doc("main")
      .collection("invoices").get()
  );
});

test("Unseeded subscriptions/main allows freshly provisioned parent onboarding until deactivated", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("subscriptions").doc("main").delete();
  });

  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE, {
    email: "alice@safiri.co.ke",
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("students").where("parentUid", "==", PARENT_ALICE).get()
  );
  await assertSucceeds(
    aliceDb.collection("students").doc("st_fresh_db").set({
      parentUid: PARENT_ALICE,
      name: "Brian Kamau",
      initials: "BK",
      parentName: "Alice Kamau",
      parentEmail: "alice@safiri.co.ke",
      parentPhone: "0712345678",
      assignedBusPlate: "",
      assignedDriverName: "",
      pickupStop: "Kilimani Stop",
      dropoffStop: "St. Mary's Academy",
      status: "NOT_BOARDED",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
});

test("Parent can atomically register a profile and child before bus assignment", async () => {
  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE, {
    email: "alice@safiri.co.ke",
    email_verified: true,
  }).firestore();
  const batch = aliceDb.batch();

  batch.set(aliceDb.collection("users").doc(PARENT_ALICE), {
    userId: PARENT_ALICE,
    email: "alice@safiri.co.ke",
    displayName: "Alice Kamau",
    role: "PARENT",
    phone: "0712345678",
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  });
  batch.set(aliceDb.collection("students").doc("st_alice_pending"), {
    parentUid: PARENT_ALICE,
    name: "Brian Kamau",
    initials: "BK",
    parentName: "Alice Kamau",
    parentEmail: "alice@safiri.co.ke",
    parentPhone: "0712345678",
    assignedBusPlate: "",
    assignedDriverName: "",
    pickupStop: "Kilimani Stop",
    dropoffStop: "St. Mary's Academy",
    status: "NOT_BOARDED",
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  });

  await assertSucceeds(batch.commit());

  await assertSucceeds(
    aliceDb.collection("students").doc("st_alice_pending").update({
      pickupStop: "Kilimani Gate",
      updatedAt: serverTimestamp(),
    })
  );

  await assertFails(
    aliceDb.collection("students").doc("st_alice_unapproved").set({
      parentUid: PARENT_ALICE,
      name: "Brian Kamau",
      initials: "BK",
      parentName: "Alice Kamau",
      parentEmail: "alice@safiri.co.ke",
      parentPhone: "0712345678",
      assignedBusPlate: "KDE 732X",
      assignedDriverName: "Erick Mwangi",
      pickupStop: "Kilimani Stop",
      dropoffStop: "St. Mary's Academy",
      status: "NOT_BOARDED",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );

  const adminDb = testEnv.authenticatedContext(ADMIN_CHIEF).firestore();
  await assertSucceeds(
    adminDb.collection("students").doc("st_alice_pending").update({
      assignedBusPlate: "KDE 732X",
      assignedDriverName: "Erick Mwangi",
      pickupStop: "Kilimani Gate",
      dropoffStop: "St. Mary's Academy",
      schoolName: "St. Mary's Academy",
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("students").doc("st_alice_pending").update({
      assignedBusPlate: "KDE 119A",
      assignedDriverName: "John Kiprop",
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("students").doc("st_alice_pending").update({
      dropoffStop: "Another school",
      updatedAt: serverTimestamp(),
    })
  );
});

test("Shadow update & PII isolation: Bob cannot read Alice's profile, Alice cannot inject ghost fields or escalate role", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(PARENT_ALICE).set({
      userId: PARENT_ALICE,
      email: "alice@safiri.co.ke",
      displayName: "Alice Kamau",
      role: "PARENT",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    });
  });

  const bobDb = testEnv.authenticatedContext(PARENT_BOB).firestore();
  await assertFails(bobDb.collection("users").doc(PARENT_ALICE).get());

  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE).firestore();
  // Role escalation via update
  await assertFails(
    aliceDb.collection("users").doc(PARENT_ALICE).update({
      role: "ADMIN",
      updatedAt: serverTimestamp(),
    })
  );
  // Ghost field injection
  await assertFails(
    aliceDb.collection("users").doc(PARENT_ALICE).update({
      isVerified: true,
      updatedAt: serverTimestamp(),
    })
  );

  // Cross-user profile delete must fail, self-delete must succeed
  await assertFails(bobDb.collection("users").doc(PARENT_ALICE).delete());
  await assertSucceeds(aliceDb.collection("users").doc(PARENT_ALICE).delete());
});

test("Email spoofing test: unverified admin email token is rejected", async () => {
  const spooferDb = testEnv.authenticatedContext("spoofer_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();

  await assertFails(spooferDb.collection("users").get());
  await assertFails(
    spooferDb.collection("alerts").doc("spoof_alert").set({
      authorUid: "spoofer_uid",
      title: "Fake Admin Alert",
      detail: "Spoofed broadcast",
      severity: "DANGER",
      status: "Ongoing",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
});

// --- 3. STUDENTS: CLIENT QUERY ALIGNMENT & ACTION-BASED UPDATES ---

test("Students: Parent can create/query own child, cannot run unfiltered list or mutate another parent's child", async () => {
  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(PARENT_BOB).firestore();
  const driverDb = testEnv.authenticatedContext(DRIVER_ERICK).firestore();
  const secondDriverDb = testEnv.authenticatedContext(DRIVER_JOHN).firestore();

  await assertSucceeds(
    aliceDb.collection("students").doc("st_alice_1").set({
      parentUid: PARENT_ALICE,
      name: "Brian Kamau",
      initials: "BK",
      parentName: "Alice Kamau",
      parentEmail: "alice@safiri.co.ke",
      parentPhone: "0712345678",
      assignedBusPlate: "",
      assignedDriverName: "",
      pickupStop: "Kilimani Stop",
      dropoffStop: "St. Mary's Academy",
      status: "NOT_BOARDED",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );

  const adminDb = testEnv.authenticatedContext(ADMIN_CHIEF).firestore();
  await assertSucceeds(
    adminDb.collection("students").doc("st_alice_1").update({
      assignedBusPlate: "KDE 732X",
      assignedDriverName: "Erick Mwangi",
      updatedAt: serverTimestamp(),
    })
  );

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("students").doc("st_bob_bus").set({
      parentUid: PARENT_BOB,
      name: "Mia Bob",
      initials: "MB",
      parentName: "Bob Kamau",
      parentEmail: "bob@safiri.co.ke",
      parentPhone: "0712345678",
      assignedBusPlate: "KDE 119A",
      assignedDriverName: "John Kiprop",
      pickupStop: "Westlands Stop",
      dropoffStop: "St. Mary's Academy",
      status: "NOT_BOARDED",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    });
  });

  // Parent transfers require a verified server-side lookup, even for admins.
  await assertFails(adminDb.doc("students/st_alice_1").update({
    parentUid: PARENT_BOB, parentEmail: "bob@example.org", updatedAt: serverTimestamp()
  }));
  // Query aligned with rule
  await assertSucceeds(
    aliceDb.collection("students").where("parentUid", "==", PARENT_ALICE).get()
  );
  await assertSucceeds(
    driverDb.collection("students").where("assignedBusPlate", "==", "KDE 732X").get()
  );
  await assertSucceeds(
    secondDriverDb.collection("students").where("assignedBusPlate", "==", "KDE 119A").get()
  );
  await assertFails(driverDb.collection("students").get());
  await assertFails(driverDb.collection("students").doc("st_bob_bus").get());
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("drivers").doc(DRIVER_JOHN).update({ active: false });
  });
  await assertFails(
    secondDriverDb.collection("students").where("assignedBusPlate", "==", "KDE 119A").get()
  );

  // Unfiltered list query by parent MUST fail
  await assertFails(aliceDb.collection("students").get());

  // Cross-parent read/write fails
  await assertFails(bobDb.collection("students").doc("st_alice_1").get());
  await assertFails(
    bobDb.collection("students").doc("st_alice_1").update({
      parentNote: "Malicious edit",
      updatedAt: serverTimestamp(),
    })
  );

  // Parent cannot mark child BOARDED directly (Driver/Admin action only)
  await assertFails(
    aliceDb.collection("students").doc("st_alice_1").update({
      status: "BOARDED",
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("students").doc("st_alice_1").update({
      pickupStop: "Unapproved stop",
      updatedAt: serverTimestamp(),
    })
  );

  // Parent CAN mark child ABSENT with note
  await assertSucceeds(
    aliceDb.collection("students").doc("st_alice_1").update({
      status: "ABSENT",
      absentReason: "Doctor appointment",
      parentNote: "Will resume tomorrow",
      updatedAt: serverTimestamp(),
    })
  );

  // Verified Driver CAN board child
  await assertSucceeds(
    driverDb.collection("students").doc("st_alice_1").update({
      status: "BOARDED",
      boardedTime: "7:15 AM",
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    driverDb.collection("students").doc("st_bob_bus").update({
      status: "BOARDED",
      boardedTime: "7:15 AM",
      updatedAt: serverTimestamp(),
    })
  );
});

// --- 4. RESOURCE POISONING & OTHER COLLECTIONS ---

test("Resource poisoning: overly long or invalid document IDs are rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE).firestore();
  const oversizedId = "a".repeat(200);
  await assertFails(
    aliceDb.collection("community_incidents").doc(oversizedId).set({
      reporterUid: PARENT_ALICE,
      title: "Traffic delay",
      location: "Ngong Rd",
      category: "Traffic",
      votes: 1,
      isActive: true,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
});

test("Messages, alerts, incidents & fleet buses enforce RBAC and bounded queries", async () => {
  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE).firestore();
  const driverDb = testEnv.authenticatedContext(DRIVER_ERICK).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_CHIEF).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("students").doc("st_alice_message").set({
      parentUid: PARENT_ALICE,
      assignedBusPlate: "KDE 732X",
    });
    await db.collection("interportal_messages").doc("msg_other_bus").set({
      senderUid: PARENT_BOB,
      senderName: "Bob Kamau",
      senderRole: "PARENT",
      recipientRole: "DRIVER",
      targetBusPlate: "KDE 119A",
      content: "Message for the other bus",
      createdAt: serverTimestamp(),
    });
  });

  // Parent can post own PARENT interportal message
  await assertSucceeds(
    aliceDb.collection("interportal_messages").doc("msg_101").set({
      senderUid: PARENT_ALICE,
      senderName: "Alice Kamau",
      senderRole: "PARENT",
      recipientRole: "DRIVER",
      targetBusPlate: "KDE 732X",
      studentId: "st_alice_message",
      content: "Brian is ready at Kilimani gate.",
      displayTime: "7:10 AM",
      createdAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("interportal_messages").doc("msg_wrong_bus").set({
      senderUid: PARENT_ALICE,
      senderName: "Alice Kamau",
      senderRole: "PARENT",
      recipientRole: "DRIVER",
      targetBusPlate: "KDE 119A",
      studentId: "st_alice_message",
      content: "Attempt to message another bus",
      createdAt: serverTimestamp(),
    })
  );
  await assertSucceeds(
    driverDb.collection("interportal_messages")
      .where("targetBusPlate", "==", "KDE 732X")
      .get()
  );
  await assertFails(driverDb.collection("interportal_messages").get());
  await assertFails(driverDb.collection("interportal_messages").doc("msg_other_bus").get());

  await assertSucceeds(
    driverDb.collection("interportal_messages").doc("msg_driver_own_bus").set({
      senderUid: DRIVER_ERICK,
      senderName: "Erick Mwangi",
      senderRole: "DRIVER",
      recipientRole: "PARENT",
      targetBusPlate: "KDE 732X",
      content: "Bus is approaching the stop.",
      createdAt: serverTimestamp(),
    })
  );
  await assertFails(
    driverDb.collection("interportal_messages").doc("msg_driver_other_bus").set({
      senderUid: DRIVER_ERICK,
      senderName: "Erick Mwangi",
      senderRole: "DRIVER",
      recipientRole: "PARENT",
      targetBusPlate: "KDE 119A",
      content: "Attempt to message another bus.",
      createdAt: serverTimestamp(),
    })
  );

  // Parent CANNOT impersonate DRIVER role in messages
  await assertFails(
    aliceDb.collection("interportal_messages").doc("msg_spoof").set({
      senderUid: PARENT_ALICE,
      senderName: "Fake Driver",
      senderRole: "DRIVER",
      recipientRole: "ALL",
      targetBusPlate: "KDE 732X",
      content: "Fake route cancel",
      createdAt: serverTimestamp(),
    })
  );

  // Parent CANNOT create official BusAlert (Driver/Admin only)
  await assertFails(
    aliceDb.collection("alerts").doc("alert_1").set({
      authorUid: PARENT_ALICE,
      title: "False SOS",
      detail: "Spoof",
      severity: "DANGER",
      status: "Ongoing",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );

  // Driver CAN create official SOS alert and Admin CAN resolve it
  await assertSucceeds(
    driverDb.collection("alerts").doc("alert_sos_1").set({
      authorUid: DRIVER_ERICK,
      title: "EMERGENCY SOS TRIGGERED",
      detail: "Tire puncture on Ngong Rd",
      severity: "DANGER",
      status: "Ongoing",
      busPlate: "KDE 732X",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
  await assertSucceeds(
    adminDb.collection("alerts").doc("alert_sos_1").update({
      status: "Resolved",
      updatedAt: serverTimestamp(),
    })
  );
  // Terminal status locking: resolved alert cannot be edited further even by driver
  await assertFails(
    driverDb.collection("alerts").doc("alert_sos_1").update({
      status: "Ongoing",
      updatedAt: serverTimestamp(),
    })
  );

  // Community incident + upvote (+1 only)
  await assertSucceeds(
    aliceDb.collection("community_incidents").doc("inc_101").set({
      reporterUid: PARENT_ALICE,
      title: "Rain slowing Ngong Rd",
      location: "Kilimani Junction",
      category: "Weather",
      votes: 1,
      isActive: true,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
  await assertSucceeds(
    driverDb.collection("community_incidents").doc("inc_101").update({
      votes: 2,
      updatedAt: serverTimestamp(),
    })
  );
  // Jumping votes +50 is rejected
  await assertFails(
    driverDb.collection("community_incidents").doc("inc_101").update({
      votes: 52,
      updatedAt: serverTimestamp(),
    })
  );

  // Fleet bus created by Admin, telemetry updated by assigned Driver only
  await assertSucceeds(
    adminDb.collection("fleet_buses").doc("bus_732x").set({
      plate: "KDE 732X",
      driverUid: DRIVER_ERICK,
      driverName: "Erick Mwangi",
      studentCount: 18,
      occupancyCount: 12,
      capacity: 22,
      status: "On Time",
      speed: 42,
      lat: -1.2921,
      lng: 36.8219,
      updatedAt: serverTimestamp(),
    })
  );
  await assertSucceeds(
    driverDb.collection("fleet_buses").doc("bus_732x").update({
      lat: -1.2935,
      fixAt: serverTimestamp(),
      lng: 36.8205,
      speed: 38,
      occupancyCount: 14,
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(driverDb.doc("fleet_buses/bus_732x").update({
    lat: -1.284, fixAt: new Date(Date.now() - 180000), updatedAt: serverTimestamp()
  }));
  await assertFails(driverDb.doc("fleet_buses/bus_732x").update({
    lat: -1.284, fixAt: new Date(Date.now() + 180000), updatedAt: serverTimestamp()
  }));
  await assertFails(
    aliceDb.collection("fleet_buses").doc("bus_732x").update({
      status: "Delayed",
      updatedAt: serverTimestamp(),
    })
  );
});

test("Notification channel preference and admin-only transport fee eligibility rules", async () => {
  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE, {
    email: "alice@safiri.co.ke",
    email_verified: true,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_CHIEF).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(PARENT_ALICE).set({
      userId: PARENT_ALICE,
      email: "alice@safiri.co.ke",
      displayName: "Alice Kamau",
      role: "PARENT",
      phone: "0712345678",
      notificationChannel: "WHATSAPP",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(PARENT_ALICE).update({
      notificationChannel: "ALL",
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(PARENT_ALICE).update({
      notificationChannel: "TELEGRAM",
      updatedAt: serverTimestamp(),
    })
  );

  // Parent cannot self-assign PAID transport fee status on student create
  await assertFails(
    aliceDb.collection("students").doc("st_fee_spoof").set({
      parentUid: PARENT_ALICE,
      name: "Brian Kamau",
      initials: "BK",
      parentName: "Alice Kamau",
      parentEmail: "alice@safiri.co.ke",
      parentPhone: "0712345678",
      assignedBusPlate: "",
      assignedDriverName: "",
      pickupStop: "Kilimani Stop",
      dropoffStop: "St. Mary's Academy",
      status: "NOT_BOARDED",
      transportFeeStatus: "PAID",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );

  // Parent can create with PENDING (or omit), and only Admin can mark PAID/SUSPENDED
  await assertSucceeds(
    aliceDb.collection("students").doc("st_fee_valid").set({
      parentUid: PARENT_ALICE,
      name: "Brian Kamau",
      initials: "BK",
      parentName: "Alice Kamau",
      parentEmail: "alice@safiri.co.ke",
      parentPhone: "0712345678",
      assignedBusPlate: "",
      assignedDriverName: "",
      pickupStop: "Kilimani Stop",
      dropoffStop: "St. Mary's Academy",
      status: "NOT_BOARDED",
      transportFeeStatus: "PENDING",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("students").doc("st_fee_valid").update({
      transportFeeStatus: "PAID",
      updatedAt: serverTimestamp(),
    })
  );
  await assertSucceeds(
    adminDb.collection("students").doc("st_fee_valid").update({
      transportFeeStatus: "PAID",
      updatedAt: serverTimestamp(),
    })
  );

  // Student photoUrl: valid https:// Supabase URL succeeds; http:// or javascript: fails
  await assertSucceeds(
    aliceDb.collection("students").doc("st_fee_valid").update({
      photoUrl: "https://example.supabase.co/storage/v1/object/public/safiri-storage/students/st_fee_valid.jpg",
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("students").doc("st_fee_valid").update({
      photoUrl: "http://insecure.example.com/photo.jpg",
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("students").doc("st_fee_valid").update({
      photoUrl: "javascript:alert(1)",
      updatedAt: serverTimestamp(),
    })
  );
});

test("Firebase Cloud storage: valid JPEG data-URI student photos and admin-only transit_reports backups", async () => {
  const aliceDb = testEnv.authenticatedContext(PARENT_ALICE, {
    email: "alice@safiri.co.ke",
    email_verified: true,
  }).firestore();
  const driverDb = testEnv.authenticatedContext(DRIVER_ERICK).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_CHIEF).firestore();

  await assertSucceeds(
    aliceDb.collection("students").doc("st_photo_data_uri").set({
      parentUid: PARENT_ALICE,
      name: "Wanjiku Kamau",
      initials: "WK",
      parentName: "Alice Kamau",
      parentEmail: "alice@safiri.co.ke",
      parentPhone: "0712345678",
      assignedBusPlate: "",
      assignedDriverName: "",
      pickupStop: "Kilimani Stop",
      dropoffStop: "St. Mary's Academy",
      status: "NOT_BOARDED",
      photoUrl: "data:image/jpeg;base64,/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAA==",
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    })
  );

  // Non-JPEG data URI and oversized base64 payloads must be rejected
  await assertFails(
    aliceDb.collection("students").doc("st_photo_data_uri").update({
      photoUrl: "data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg==",
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    aliceDb.collection("students").doc("st_photo_data_uri").update({
      photoUrl: "data:image/jpeg;base64," + "A".repeat(160000),
      updatedAt: serverTimestamp(),
    })
  );

  const reportPayload = {
    monthTag: "2026-12",
    schoolName: "St. Mary's Academy",
    studentCount: 12,
    paidCount: 10,
    driverCount: 3,
    csvContent: "Student,Bus,Fee\nBrian Kamau,KDE 732X,PAID\n",
    createdByUid: ADMIN_CHIEF,
    updatedAt: serverTimestamp(),
  };

  // Admin can create, read, list, and delete transit_reports backups
  await assertSucceeds(
    adminDb.collection("transit_reports").doc("report_2026_12").set(reportPayload)
  );
  await assertSucceeds(
    adminDb.collection("transit_reports").doc("report_2026_12").get()
  );
  await assertSucceeds(
    adminDb.collection("transit_reports").get()
  );

  // Parents and Drivers cannot read or write transit_reports backups
  await assertFails(
    aliceDb.collection("transit_reports").doc("report_2026_12").get()
  );
  await assertFails(
    aliceDb.collection("transit_reports").doc("report_spoof").set({
      ...reportPayload,
      createdByUid: PARENT_ALICE,
    })
  );
  await assertFails(
    driverDb.collection("transit_reports").doc("report_2026_12").get()
  );
  await assertSucceeds(
    adminDb.collection("transit_reports").doc("report_2026_12").delete()
  );
});


const routePlate = "KDE 732X";
const otherPlate = "KDE 119A";
const session = uid => testEnv.authenticatedContext(uid).firestore();
const sos = () => ({
  title: "EMERGENCY SOS TRIGGERED", authorUid: DRIVER_ERICK,
  severity: "DANGER", status: "Ongoing", busPlate: routePlate,
  detail: "Dispatch assistance needed", createdAt: serverTimestamp(), updatedAt: serverTimestamp()
});

test("route listeners require an active driver or current guardian assignment", async () => {
  await testEnv.withSecurityRulesDisabled(async ctx => {
    const db = ctx.firestore();
    await db.doc("students/alice_child").set({parentUid:PARENT_ALICE, assignedBusPlate:routePlate});
    await db.doc("fleet_buses/a").set({plate:routePlate, driverUid:DRIVER_ERICK, status:"Active"});
    await db.doc("fleet_buses/b").set({plate:otherPlate, driverUid:DRIVER_JOHN, status:"Active"});
    await db.doc("alerts/a").set(sos());
  });
  const alice = session(PARENT_ALICE), bob = session(PARENT_BOB), driver = session(DRIVER_ERICK);
  const route = (db, uid, plate) => db.doc("users/"+uid+"/routes/"+plate).set({studentId:"alice_child"});
  await assertFails(route(bob, PARENT_BOB, routePlate));
  await assertFails(route(bob, PARENT_ALICE, routePlate));
  await assertFails(route(alice, PARENT_ALICE, otherPlate));
  await assertSucceeds(route(alice, PARENT_ALICE, routePlate));
  await assertSucceeds(alice.collection("fleet_buses").where("plate","==",routePlate).get());
  await assertSucceeds(alice.collection("alerts").where("busPlate","==",routePlate).get());
  await assertFails(alice.collection("fleet_buses").where("status","==","Active").get());
  await assertFails(alice.doc("fleet_buses/b").get());
  await assertFails(bob.doc("alerts/a").get());
  await assertFails(driver.doc("fleet_buses/b").get());
  await assertSucceeds(driver.collection("fleet_buses").where("plate","==",routePlate)
    .where("driverUid","==",DRIVER_ERICK).get());
  await testEnv.withSecurityRulesDisabled(async ctx => {
    const db = ctx.firestore();
    await db.doc("students/alice_child").update({assignedBusPlate:otherPlate});
    await db.doc("drivers/"+DRIVER_ERICK).update({active:false});
  });
  await assertFails(alice.doc("fleet_buses/a").get());
  await assertFails(alice.doc("alerts/a").get());
  await assertFails(driver.doc("fleet_buses/a").get());
  await assertFails(driver.doc("alerts/b").set(sos()));
});

test("expired billing still permits assigned SOS, admin acknowledgement and individual resolution", async () => {
  await testEnv.withSecurityRulesDisabled(ctx =>
    ctx.firestore().doc("subscriptions/main").update({currentPeriodEnd:serverTimestamp()}));
  const driver = session(DRIVER_ERICK), admin = session(ADMIN_CHIEF);
  await assertFails(driver.doc("alerts/wrong").set({...sos(),busPlate:otherPlate}));
  await assertFails(driver.doc("alerts/news").set({...sos(),title:"Other"}));
  await assertFails(driver.doc("alerts/forged").set({...sos(),acknowledgedBy:ADMIN_CHIEF}));
  await assertSucceeds(driver.doc("alerts/sos").set(sos()));
  await assertSucceeds(admin.collection("alerts").where("status","in",["Ongoing","Upcoming","Scheduled"]).get());
  await assertSucceeds(driver.collection("alerts").where("busPlate","==",routePlate).get());
  const { serverTimestamp: stamp } = require("firebase/firestore");
  const ack = { acknowledgedBy:ADMIN_CHIEF, acknowledgedAt:stamp(), updatedAt:stamp() };
  await assertFails(driver.doc("alerts/sos").update(ack));
  await assertSucceeds(admin.doc("alerts/sos").update(ack));
  await assertFails(admin.doc("alerts/sos").update(ack));
  await assertFails(driver.doc("alerts/sos").update({status:"Resolved"}));
  await assertSucceeds(admin.doc("alerts/sos").update({status:"Resolved",updatedAt:stamp()}));
});

function portalProfile(uid, role) {
  return {
    userId: uid, displayName: "Test profile", email: uid + "@example.test",
    role, createdAt: serverTimestamp(), updatedAt: serverTimestamp()
  };
}

test("Staff portal access follows current approval while new parents can check for a missing profile", async () => {
  const admin = session(ADMIN_CHIEF), driver = session(DRIVER_ERICK), parent = session(PARENT_ALICE);
  await assertSucceeds(parent.doc("users/" + PARENT_ALICE).get());
  await assertSucceeds(parent.doc("users/" + PARENT_ALICE).set(portalProfile(PARENT_ALICE, "PARENT")));
  await assertSucceeds(parent.doc("users/" + PARENT_ALICE).get());
  await testEnv.withSecurityRulesDisabled(async ctx => {
    const db = ctx.firestore();
    await db.doc("users/" + DRIVER_ERICK).set(portalProfile(DRIVER_ERICK, "DRIVER"));
    await db.doc("users/" + ADMIN_CHIEF).set(portalProfile(ADMIN_CHIEF, "ADMIN"));
  });
  await assertSucceeds(driver.doc("users/" + DRIVER_ERICK).get());
  await assertSucceeds(admin.doc("users/" + ADMIN_CHIEF).get());
  await assertSucceeds(admin.doc("drivers/" + DRIVER_ERICK).update({active: false, updatedAt: serverTimestamp()}));
  await assertFails(driver.doc("users/" + DRIVER_ERICK).get());
  await assertSucceeds(admin.doc("users/" + DRIVER_ERICK).get());
  await assertSucceeds(admin.doc("drivers/" + DRIVER_ERICK).update({active: true, updatedAt: serverTimestamp()}));
  await assertSucceeds(driver.doc("users/" + DRIVER_ERICK).get());
  await testEnv.withSecurityRulesDisabled(ctx => ctx.firestore().doc("admins/" + ADMIN_CHIEF).delete());
  await assertFails(admin.doc("users/" + ADMIN_CHIEF).get());
  await assertFails(admin.collection("students").get());
});

test("Portal roles are immutable in client profile edits, including admin edits", async () => {
  const parent = session(PARENT_ALICE), admin = session(ADMIN_CHIEF);
  const path = "users/" + PARENT_ALICE;
  await assertSucceeds(parent.doc(path).set(portalProfile(PARENT_ALICE, "PARENT")));
  await assertSucceeds(admin.doc(path).update({displayName: "Updated name", updatedAt: serverTimestamp()}));
  for (const role of ["DRIVER", "ADMIN"]) {
    await assertFails(parent.doc(path).update({role}));
    await assertFails(admin.doc(path).update({role}));
  }
  await assertFails(parent.doc("admins/" + PARENT_ALICE).set({uid: PARENT_ALICE}));
  await assertFails(admin.doc("admins/" + PARENT_ALICE).set({uid: PARENT_ALICE}));
  await assertFails(parent.doc("drivers/" + DRIVER_ERICK).update({active: false}));
  await assertFails(session(DRIVER_ERICK).doc("drivers/" + DRIVER_ERICK).update({busPlate: otherPlate}));
  await assertFails(admin.doc("users/" + ADMIN_CHIEF).set(portalProfile(ADMIN_CHIEF, "DRIVER")));
  await assertSucceeds(admin.doc("users/" + ADMIN_CHIEF).set(portalProfile(ADMIN_CHIEF, "ADMIN")));
});

test("Only active drivers and administrators have staff access to closed incidents", async () => {
  const path = "community_incidents/closed";
  await testEnv.withSecurityRulesDisabled(ctx => ctx.firestore().doc(path).set({
    reporterUid: PARENT_ALICE, isActive: false
  }));
  const driver = session(DRIVER_ERICK), admin = session(ADMIN_CHIEF);
  await assertSucceeds(driver.doc(path).get());
  await assertSucceeds(admin.doc("drivers/" + DRIVER_ERICK).update({active:false}));
  await assertFails(driver.doc(path).get());
  await assertFails(driver.collection("community_incidents").get());
  await assertSucceeds(admin.doc(path).get());
  await assertSucceeds(session(PARENT_ALICE).doc(path).get());
  await assertFails(session(PARENT_BOB).doc(path).get());
});

test("Parent attendance changes stop at boarding and resume after a staff reset", async () => {
  const path = "students/attendance";
  const parent = session(PARENT_ALICE), driver = session(DRIVER_ERICK), admin = session(ADMIN_CHIEF);
  const student = {
    parentUid: PARENT_ALICE, name: "Example Child", initials: "EC", parentName: "Test Parent",
    parentEmail: "guardian@example.test", parentPhone: "0000000000", assignedBusPlate: "",
    assignedDriverName: "", pickupStop: "Gate", dropoffStop: "School", status: "NOT_BOARDED",
    createdAt: serverTimestamp(), updatedAt: serverTimestamp()
  };
  await assertSucceeds(parent.doc(path).set(student));
  await assertSucceeds(admin.doc(path).update({assignedBusPlate: routePlate, assignedDriverName: "Test Driver"}));
  await assertSucceeds(parent.doc(path).update({status:"ABSENT", absentReason:"Appointment"}));
  await assertSucceeds(parent.doc(path).update({status:"NOT_BOARDED"}));
  for (const status of ["BOARDED", "DROPPED_OFF"]) {
    await assertSucceeds(driver.doc(path).update({status, boardedTime:"7:45 AM"}));
    await assertFails(parent.doc(path).update({status:"ABSENT"}));
    await assertFails(parent.doc(path).update({status:"NOT_BOARDED"}));
    await assertFails(driver.doc(path).update({assignedBusPlate:otherPlate}));
    await assertFails(driver.doc(path).update({parentUid:PARENT_BOB}));
  }
  await assertSucceeds(driver.doc(path).update({status:"NOT_BOARDED"}));
  await assertSucceeds(parent.doc(path).update({status:"ABSENT"}));
});

test("A revoked admin loses roster updates and staff-only collections", async () => {
  const admin = session(ADMIN_CHIEF);
  await assertSucceeds(admin.collection("drivers").get());
  await assertSucceeds(admin.collection("users").get());
  await testEnv.withSecurityRulesDisabled(ctx => ctx.firestore().doc("admins/" + ADMIN_CHIEF).delete());
  await assertFails(admin.collection("drivers").get());
  await assertFails(admin.collection("users").get());
  await assertFails(admin.collection("transit_reports").get());
  await assertFails(admin.doc("drivers/" + DRIVER_ERICK).update({active:false}));
  await assertFails(admin.collection("subscriptions/main/invoices").get());
});

test("Open staff sessions receive changes to their own approval records", async () => {
  const assert = require("node:assert/strict");
  for (const [uid, collection] of [[DRIVER_ERICK, "drivers"], [ADMIN_CHIEF, "admins"]]) {
    const ref = session(uid).doc(collection + "/" + uid);
    const changes = [];
    let close;
    try {
      await new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error("Approval listener timed out")), 10000);
        const finish = error => {
          clearTimeout(timer);
          if (error) reject(error);
          else resolve();
        };
        close = ref.onSnapshot(snapshot => {
          if (snapshot.metadata.fromCache || snapshot.metadata.hasPendingWrites) return;
          const active = collection === "drivers" ? snapshot.get("active") === true : snapshot.exists;
          changes.push(active);
          if (changes.length === 1) {
            testEnv.withSecurityRulesDisabled(ctx => {
              const grant = ctx.firestore().doc(ref.path);
              return collection === "drivers" ? grant.update({active: false}) : grant.delete();
            }).catch(finish);
          } else if (!active) finish();
        }, finish);
      });
      assert.deepEqual(changes, [true, false]);
    } finally {
      close?.();
    }
  }
});

const newSchoolUser = (uid, verified = true) => testEnv.authenticatedContext(uid, {
  email: uid + "@example.org", email_verified: verified,
}).firestore();
const timestamp = () => require("firebase/firestore").serverTimestamp();
const schoolData = uid => ({
  ownerUid: uid, name: "New School", administrator: "A. User", createdAt: timestamp(),
});
test("school opening requires verified email and never authorizes another school's records", async () => {
  const uid = "newowner";
  const user = newSchoolUser(uid);
  const path = "schools/" + uid;
  for (const other of [testEnv.unauthenticatedContext().firestore(), newSchoolUser(uid, false), newSchoolUser("outsider")]) {
    await assertFails(other.doc(path).set(schoolData(uid)));
    await assertFails(other.doc(path).get());
  }
  await assertFails(user.doc(path).set({...schoolData(uid), role: "ADMIN"}));
  await assertFails(user.doc(path).set({...schoolData(uid), name: "   "}));
  await assertFails(user.doc(path).set(schoolData("other")));
  await assertSucceeds(user.doc(path).get());
  await assertSucceeds(user.doc(path).set(schoolData(uid)));
  await assertSucceeds(user.doc(path).get());
  await assertSucceeds(user.doc(path).update({name:"Updated School"}));
  await assertFails(user.doc(path).update({ownerUid:"other"}));
  await assertFails(user.doc(path).delete());
  await assertFails(user.collection("schools").get());
  await assertSucceeds(newSchoolUser("other").doc("schools/other").set(schoolData("other")));
  await assertFails(newSchoolUser("other").doc(path).get());
  await assertFails(newSchoolUser(uid, false).doc(path).get());
  await assertFails(user.doc("admins/" + uid).set({uid}));
  await assertFails(user.collection("students").get());
  await assertFails(user.collection("fleet_buses").get());
  await assertFails(user.doc("school_access/main").get());
});

test("only a verified recipient can convert a pending application, atomically and without legacy approval", async () => {
  const uid = "applicant", email = uid + "@example.org";
  const path = "school_requests/pending1";
  await testEnv.withSecurityRulesDisabled(ctx => ctx.firestore().doc(path).set({
    status:"pending", schoolName:"New School", email, name:"A. User"
  }));
  const user = newSchoolUser(uid);
  const query = db => db.collection("school_requests").where("email","==",email).where("status","==","pending");
  await assertFails(query(newSchoolUser(uid, false)).limit(1).get());
  await assertFails(query(newSchoolUser("wrong")).limit(1).get());
  await assertFails(query(user).get());
  await assertFails(user.collection("school_requests").limit(1).get());
  const pending = await assertSucceeds(query(user).limit(1).get());
  require("node:assert/strict").equal(pending.size, 1);
  const batchFor = (db, data) => db.batch().set(db.doc("schools/" + uid), schoolData(uid))
        .update(db.doc(path), {registeredAt:timestamp(), ...data}).commit();
  await assertFails(user.doc(path).update({status:"registered",registeredAt:timestamp()}));
  await assertFails(batchFor(user, {status:"approved"}));
  await assertFails(batchFor(user, {status:"registered",email:"other@example.org"}));
  await assertSucceeds(batchFor(user, {status:"registered"}));
  require("node:assert/strict").equal((await query(user).limit(1).get()).size, 0);
});

test("school owners manage isolated buses, drivers, and stops; parents need verified access for stops", async () => {
  const owner = newSchoolUser("schoolA");
  const otherOwner = newSchoolUser("schoolB");
  const parent = newSchoolUser("parentA");
  const code = "SAF123";
  await assertSucceeds(owner.doc("schools/schoolA").set({
    ownerUid: "schoolA", name: "Sunrise Academy", administrator: "Principal A",
    joinCode: code, createdAt: timestamp(),
  }));
  await assertSucceeds(otherOwner.doc("schools/schoolB").set(schoolData("schoolB")));

  const review = "school_verifications/schoolA";
  const verdict = {status:"approved", name:"Sunrise Academy", administrator:"Principal A"};
  await assertFails(owner.doc(review).set(verdict));
  await assertFails(owner.doc("school_roster/fake").set({role:"driver"}));
  await assertFails(owner.doc("school_audit/fake").set({action:"approved"}));
  await assertFails(owner.collection("schools/schoolA/members").get());
  await assertFails(parent.doc("schools/schoolA/members/parentA").set({
    uid:"parentA", parentName:"Parent A", email:"parentA@example.org", studentName:"Child A",
    studentGrade:"3", stopName:"Main", schoolCode:code, createdAt:timestamp(), updatedAt:timestamp(),
  }));
  await testEnv.withSecurityRulesDisabled(ctx => ctx.firestore().doc(review).set(verdict));
  await assertFails(owner.doc(review).get());
  // School code registry: create by owner, get by signed-in parent, no list, no spoof
  await assertFails(otherOwner.doc("school_codes/" + code).set({
    schoolUid: "schoolA", schoolName: "Spoof", active: true, createdAt: timestamp(),
  }));
  await assertSucceeds(owner.doc("school_codes/" + code).set({
    schoolUid: "schoolA", schoolName: "Sunrise Academy", active: true, createdAt: timestamp(),
  }));
  await assertSucceeds(parent.doc("school_codes/" + code).get());
  await assertFails(parent.collection("school_codes").get());
  await assertFails(otherOwner.doc("school_codes/" + code).delete());

  // Only the callable may write fleet and assignment state
  for (const path of ["buses/bus1", "drivers/drv1", "trips/t1", "incidents/i1",
    "buses/bus1/documents/insurance","students/s1","attendants/a1","parents/p1"]) {
    const ref = owner.doc("schools/schoolA/" + path);
    await testEnv.withSecurityRulesDisabled(ctx => ctx.firestore().doc(ref.path).set({active:true}));
    await assertFails(ref.update({active:false}));
    await assertFails(ref.delete());
    if (path === "buses/bus1" || path === "drivers/drv1") await assertSucceeds(ref.get());
    else await assertFails(ref.get());
  }
  await assertFails(owner.doc("schools/schoolA/buses/bus1").set({
    plate: "KDG 101A", capacity: 32, active: true, createdAt: timestamp(), updatedAt: timestamp(),
  }));
  await assertFails(otherOwner.doc("schools/schoolA/buses/bus1").get());
  await assertFails(parent.doc("schools/schoolA/buses/bus1").get());

  await assertFails(owner.doc("schools/schoolA/drivers/drv1").set({
    name: "Grace Wanjiku", email: "grace@sunrise.ke", busPlate: "KDG 101A",
    active: true, createdAt: timestamp(), updatedAt: timestamp(),
  }));
  await assertFails(otherOwner.doc("schools/schoolA/drivers/drv1").get());
  await assertFails(parent.doc("schools/schoolA/drivers/drv1").get());

  await assertSucceeds(owner.doc("schools/schoolA/stops/stop1").set({
    name: "Westlands Stage", busPlate: "KDG 101A", order: 1,
    lat: -1.267, lng: 36.811, createdAt: timestamp(), updatedAt: timestamp(),
  }));
  await assertFails(parent.doc("schools/schoolA/stops/stop1").get());

  // Parent cannot join with wrong school code or spoof another UID
  await assertFails(parent.doc("schools/schoolA/members/parentA").set({
    uid: "parentA", parentName: "Parent A", email: "parenta@example.org",
    studentName: "Liam", studentGrade: "Grade 4", stopName: "Westlands Stage",
    schoolCode: "BAD999", createdAt: timestamp(), updatedAt: timestamp(),
  }));
  await assertFails(parent.doc("schools/schoolA/members/other").set({
    uid: "other", parentName: "Parent A", email: "parenta@example.org",
    studentName: "Liam", studentGrade: "Grade 4", stopName: "Westlands Stage",
    schoolCode: code, createdAt: timestamp(), updatedAt: timestamp(),
  }));
  await assertSucceeds(parent.doc("schools/schoolA/members/parentA").set({
    uid: "parentA", parentName: "Parent A", email: "parenta@example.org",
    studentName: "Liam", studentGrade: "Grade 4", stopName: "Westlands Stage",
    schoolCode: code, createdAt: timestamp(), updatedAt: timestamp(),
  }));
  // A code and self-reported child details alone cannot reveal pickup points.
  await assertFails(parent.doc("schools/schoolA/stops/stop1").get());
  const link = "schools/schoolA/parent_access/parentA";
  const verifiedParent = testEnv.authenticatedContext("parentA", {phone_number:"+254700000000"}).firestore();
  await assertFails(verifiedParent.doc(link).set({phone:"+254700000000"}));
  await testEnv.withSecurityRulesDisabled(ctx => ctx.firestore().doc(link).set({phone:"+254700000000"}));
  await assertSucceeds(verifiedParent.doc("schools/schoolA/stops/stop1").get());
  await testEnv.withSecurityRulesDisabled(ctx => ctx.firestore().doc(link).delete());
  await assertFails(verifiedParent.doc("schools/schoolA/stops/stop1").get());
  await assertFails(parent.collection("schools/schoolA/members").get());
  await assertFails(parent.doc("schools/schoolA/buses/bus1").get());
  // Owner can list members and remove enrollment
  await assertSucceeds(owner.collection("schools/schoolA/members").get());
  await assertSucceeds(owner.doc("schools/schoolA/members/parentA").delete());
  await assertSucceeds(owner.doc("schools/schoolA").update({ name: "Another School" }));
  await assertFails(owner.collection("schools/schoolA/members").get());
  // Never grants root admin access
  await assertFails(owner.collection("students").get());
});

test("schoolFleet isolates identical rosters and serializes competing dispatches", async () => {
  const assert = require("node:assert/strict");
  const {initializeApp, deleteApp} = require("firebase-admin/app");
  const {getFirestore,FieldValue} = require("firebase-admin/firestore");
  const app = initializeApp({projectId:PROJECT_ID},"fleet-test");
  const db = getFirestore(app);
  try {
    const api = require("./functions/src/fleet")(db, {
      HttpsError:Error, stamp:()=>FieldValue.serverTimestamp(),
      auth:{getUser:async uid=>({email:uid+"@example.org",emailVerified:true,tokensValidAfterTime:"2025-01-01"})},
      now:()=>Date.parse("2027-02-01T05:00:00Z"),
    });
    const call = (uid,action,data={}) => api({auth:{uid,token:{email:uid+"@example.org",email_verified:true,
      auth_time:1800000000}},data:{schoolId:uid,action,...data}});
    const first = "fleetA", second = "fleetB";
    const rows = {buses:[{plate:"KDB 100F",capacity:22}],
      drivers:[{name:"Test driver",email:"driver@example.org",phone:"0700000001"}],
      attendants:[{name:"Test attendant",phone:"0700000002"}]};
    for (const uid of [first,second]) {
      const profile = {ownerUid:uid,name:"School",administrator:"Admin"};
      await db.doc("schools/"+uid).set(profile);
      await assert.rejects(call(uid,"dashboard"),/permission-denied/);
      await db.doc("school_verifications/"+uid).set({...profile,status:"approved"});
      for (const [kind,list] of Object.entries(rows)) await call(uid,"import",{kind,rows:list});
      await assert.rejects(call(uid,"import",{kind:"buses",rows:rows.buses}),/failed-precondition/);
    }
    const legacy = db.doc("schools/"+second+"/drivers/legacy");
    await legacy.set({name:"Legacy driver",email:"legacy@example.org",active:true,busPlate:"KDB 100F"});
    await assert.rejects(call(second,"linkDriver",{id:"legacy",phone:"0700000001"}),/failed-precondition/);
    await call(second,"linkDriver",{id:"legacy",phone:"0700000009"});
    assert.equal((await legacy.get()).get("phone"),"254700000009");
    assert.equal((await legacy.get()).get("busPlate"),"KDB 100F");
    await assert.rejects(call(second,"linkDriver",{id:"legacy",phone:"0700000008"}),/failed-precondition/);
    const {rosterKey}=require("./functions/src/fleet-policy");
    const phones={driver:"254700000001",attendant:"254700000002",coordinator:"254700000004",
      headteacher:"254700000005",parent:"254700000006"};
    const bind=async(role,phone)=>db.doc("school_roster/"+rosterKey(first,phone,role))
      .set({schoolId:first,phone,role,active:true,uid:role+"User"});
    await call(first,"import",{kind:"parents",rows:[{name:"Test Parent",phone:phones.parent}]});
    await call(first,"import",{kind:"students",rows:[{name:"Student A",admission:"AD1",guardian:phones.parent}]});
    for(const [role,phone] of Object.entries(phones))await bind(role,phone);
    let clock=Date.parse("2027-02-01T05:00:00Z");
    const trips=require("./functions/src/school-trips").handler(db,{HttpsError:Error,now:()=>clock,
      auth:{getUser:async uid=>({phoneNumber:phones[uid.replace("User","")],tokensValidAfterTime:"2025-01-01"})}});
    const event=(role,action,more={})=>trips({auth:{uid:role+"User",token:{phone_number:phones[role],
      firebase:{sign_in_provider:"phone"},auth_time:1800000000}},
      data:{schoolId:first,role,action,eventId:require("node:crypto").randomUUID(),...more}});
    const snap = await call(first,"dashboard");
    const crew = {bus:snap.buses[0].id,driver:snap.drivers[0].id,attendant:snap.attendants[0].id};
    await assert.rejects(call(second,"dispatch",crew),/failed-precondition/);
    await call(first,"service",{bus:crew.bus,due:"2027-04-01",notes:"Oil change"});
    await call(first,"check",{bus:crew.bus,checks:{brakes:true,tyres:true,lights:true,seatbelts:true,exits:true}});
    const upload = (label,expiry) => call(first,"document",{label,expiry,id:label==="licence"?crew.driver:crew.bus,
      file:"data:image/jpeg;base64,/9j/"+ "A".repeat(400)});
    for (const label of ["insurance","inspection"]) await upload(label,"2027-06-01");
    await upload("licence","2027-01-31");
    await assert.rejects(call(first,"dispatch",crew),/failed-precondition/);
    await upload("licence","2027-06-01");
    const student=snap.students[0].id;
    const invoiceData={student,term:"Term 1 2027",amount:4000,due:"2027-02-10"};
    const {id:invoice}=await call(first,"issueFee",invoiceData);
    await assert.rejects(call(first,"issueFee",invoiceData));
    await assert.rejects(call(second,"issueFee",invoiceData));
    const payment={invoice,amount:2500,channel:"mpesa",reference:"TESTMPESA01"};
    await assert.rejects(call(second,"payFee",payment));
    const receipts=await Promise.all([call(first,"payFee",payment),call(first,"payFee",payment)]);
    assert.equal(receipts[0].receipt,receipts[1].receipt);
    await assert.rejects(call(first,"payFee",{...payment,amount:500}));
    const part=await event("parent","fees");
    assert.equal(part.invoices[0].balance,1500);
    assert.equal(part.receipts.length,1);
    assert.equal(part.receipts[0].reference,undefined);
    await assert.rejects(event("driver","fees"));
    await call(first,"remindFee",{invoice});
    await assert.rejects(call(first,"remindFee",{invoice}));
    const tracking="20270101-0000-4000-8000-123456789012";
    const config={consumerKey:"fixture",consumerSecret:"fixture",ipnId:tracking,callback:"https://example.org/return"};
    const env={SAFIRI_PESAPAL_JSON:JSON.stringify({[first]:{...config,mode:"sandbox"}})};
    let merchantRef,statusCode=1;
    const fake=async(url,opts)=>{
      if(url.endsWith("RequestToken"))return Response.json({token:"fake"});
      assert.equal(opts.headers.Authorization,"Bearer fake");
      if(url.endsWith("SubmitOrderRequest")){
        const payload=JSON.parse(opts.body);
        assert.equal(payload.amount,1500);
        assert.equal(payload.billing_address.phone_number,phones.parent);
        assert.ok(!opts.body.includes("Student A"));
        merchantRef=payload.id;
        return Response.json({order_tracking_id:tracking,merchant_reference:merchantRef,
          redirect_url:new URL("/checkout?OrderTrackingId="+tracking,url).href});
      }
      assert.ok(url.endsWith("GetTransactionStatus?orderTrackingId="+tracking));
      return Response.json({order_tracking_id:tracking,merchant_reference:merchantRef,amount:1500,currency:"KES",
        status_code:statusCode,confirmation_code:"GATEWAY0001",payment_method:"MPESA"});
    };
    const payApi=require("./functions/src/school-trips").handler(db,{HttpsError:Error,now:()=>clock,
      auth:{getUser:async uid=>({phoneNumber:phones[uid.replace("User","")],tokensValidAfterTime:"2025-01-01"})},
      payments:env,requestHttp:fake});
    const checkout=(role,more={})=>payApi({auth:{uid:role+"User",token:{phone_number:phones[role],
      firebase:{sign_in_provider:"phone"},auth_time:1800000000}},
      data:{schoolId:first,role,action:"checkout",invoice,amount:1500,mode:"sandbox",...more}});
    await assert.rejects(checkout("driver"));
    await assert.rejects(checkout("parent",{schoolId:second}));
    await assert.rejects(checkout("parent",{amount:1501}));
    await assert.rejects(checkout("parent",{mode:"live"}));
    const {verify}=require("./functions/src/checkout");
    assert.equal((await checkout("parent")).mode,"sandbox");
    const testId=merchantRef;
    await checkout("parent");
    assert.equal(merchantRef,testId);
    await verify(db,merchantRef,tracking,env,fake);
    assert.equal((await db.doc("fee_checkouts/"+merchantRef).get()).get("status"),"testComplete");
    assert.equal((await db.collection("verified_transport_settlements").get()).size,0);
    assert.equal((await call(first,"finance")).summary.balance,1500);
    const bank={invoice,amount:1500,channel:"bank",reference:"BANK0001"};
    const race=await Promise.allSettled([call(first,"payFee",bank),call(first,"payFee",{...bank,reference:"BANK0002"})]);
    assert.equal(race.filter(r=>r.status==="fulfilled").length,1);
    const paid=await call(first,"finance");
    assert.equal(paid.summary.balance,0);
    const original=paid.entries.find(e=>e.channel==="mpesa").id;
    await assert.rejects(call(first,"reconcile",{entry:original,reference:payment.reference,amount:4000}));
    await call(first,"reconcile",{entry:original,reference:payment.reference,amount:2500});
    const refund={...payment,original,amount:1000,reference:"RETURN01"};
    await call(first,"refundFee",refund);
    await call(first,"refundFee",refund);
    await assert.rejects(call(first,"refundFee",{...refund,reference:"RETURN02",amount:2000}));
    const result=await call(first,"finance");
    assert.equal(result.summary.balance,1000);
    assert.equal(result.summary.net,3000);
    assert.equal(result.summary.discrepancies,0);
    assert.equal(result.summary.unreconciled,2);
    assert.equal((await call(second,"finance")).entries.length,0);

    const {settle}=require("./functions/src/settlements");
    const inbox=db.collection("verified_transport_settlements");
    const delayed={schoolId:first,invoice,amount:1000,channel:"bank",reference:"LATER0001",kind:"payment"};
    const callback=async(id,data)=>{
      const ref=inbox.doc(id);
      await ref.set(data);
      await settle(db,ref,clock);
      return (await ref.get()).data();
    };
    await callback("unverified",delayed);
    assert.equal((await call(first,"finance")).summary.balance,1000);
    const verified={...delayed,status:"verified"};
    const posted=await callback("delayed",verified);
    assert.equal(posted.status,"posted");
    assert.equal((await callback("repeated",verified)).receipt,posted.receipt);
    assert.equal((await callback("conflict",{...verified,amount:2000})).status,"review");
    assert.equal((await callback("other",{...verified,schoolId:second})).status,"review");
    assert.equal((await call(first,"finance")).summary.balance,0);
    const cost={bus:crew.bus,kind:"fuel",amount:2250,reference:"FUEL01",date:"2027-02-01"};
    await call(first,"addCost",cost);
    await assert.rejects(call(first,"addCost",cost));
    const dates={from:"2027-02-01",until:"2027-02-01"};
    const report=await call(first,"reports",dates);
    assert.equal(report.months[0].fuel,2250);
    assert.equal(report.months[0].fees-report.months[0].refunds,4000);
    assert.equal((await call(second,"reports",dates)).months.length,0);
    const {sendOne}=require("./functions/src/report-mail");
    await call(first,"scheduleReport",{frequency:"weekly",email:"other@example.org"});
    const schedule=db.doc("report_schedules/"+first);
    const mailbox=[];
    const send=(email)=>sendOne(db,{getUser:async uid=>({uid,email,emailVerified:true})},schedule,
      async packet=>mailbox.push(packet),Date.parse("2027-02-08T04:00:00Z"));
    assert.equal(await send("other@example.org"),false);
    assert.equal(await send(first+"@example.org"),true);
    assert.equal(await send(first+"@example.org"),false);
    assert.equal(mailbox.length,1);
    assert.ok(!JSON.stringify(mailbox).includes("Student A"));
    await call(first,"scheduleReport",{frequency:"off"});
    await assert.rejects(call(first,"platform"));
    const ownerEmail="info@veritasglobaladvisory.org";
    const platformApi=require("./functions/src/fleet")(db,{
      HttpsError:Error,stamp:()=>FieldValue.serverTimestamp(),now:()=>clock,
      auth:{getUser:async()=>({email:ownerEmail,emailVerified:true,tokensValidAfterTime:"2025-01-01"})}});
    const control=(action,args={})=>platformApi({auth:{uid:"platform",token:{email:ownerEmail,
      email_verified:true,auth_time:1800000000}},data:{schoolId:"platform",action,target:first,...args}});
    const settings={plan:"small",finance:true,suspended:false,grace:14};
    await control("configurePlan",settings);
    assert.equal((await call(first,"dashboard")).plan.status,"trial");
    await call(first,"requestRenewal",{days:90});
    const term={reference:"TERM0001",amount:5000,discount:20,days:90};
    await control("renewPlan",term);
    await assert.rejects(control("renewPlan",{...term,discount:0}));
    const build="testbuild001";
    await assert.rejects(call(first,"candidate",{build}));
    const candidate=await control("candidate",{build});
    assert.equal(candidate.complete,false);
    const evidence={build,phase:1,revision:0,gate:"Android parent",device:"Synthetic device",result:"blocked",proof:"Fixture only",defect:"No hardware"};
    await control("evidence",evidence);
    await assert.rejects(control("evidence",evidence));
    await assert.rejects(control("signPhase",{build,phase:1,revision:1}));
    const from="2027-02-01";
    await call(first,"pilotWindow",{from,until:"2027-02-07",baselineCalls:10,baselineTrips:100});
    await call(first,"pilotCalls",{from,calls:0});
    await call(first,"pilotFeedback",{from,role:"Parent",topic:"ETA",score:4});
    await assert.rejects(call(first,"pilotFeedback",{from,role:"Parent",topic:"ETA",score:6}));
    await call(first,"pilotSms",{from,phone:phones.parent,confirmed:true});
    await assert.rejects(call(second,"pilotCalls",{from,calls:5}));
    await assert.rejects(call(first,"pilotSummary",{target:second}));
    const overview=await control("platform");
    assert.equal(overview.schools.find(s=>s.id===first).revenue,5000);
    assert.ok(!JSON.stringify(overview).includes("Student A"));
    assert.equal((await call(first,"finance")).summary.net,4000);
    await db.doc("schools/"+first+"/stops/gate").set({name:"School gate",order:1,lat:-1.30,lng:36.9,busPlate:""});
    Object.assign(crew,{period:"morning",coordinator:phones.coordinator,headteacher:phones.headteacher,remember:true,
      passengers:[{id:student,stop:"gate",plan:"Return to school with the attendant"}]});
    const attempts = await Promise.allSettled([call(first,"dispatch",crew),call(first,"dispatch",crew)]);
    require("node:assert/strict").equal(attempts.filter(r=>r.status==="fulfilled").length,1);
    const active = (await call(first,"monitor")).trips[0];
    assert.equal((await call(first,"dashboard")).buses[0].defaultDriver,crew.driver);
    require("node:assert/strict").equal((await call(second,"monitor")).trips.length,0);
    await assert.rejects(call(first,"update",{id:active.id,aboard:0,delay:10}),/failed-precondition/);
    const trip=active.id;
    const sample={trip,bus:crew.bus,lat:-1.31,lng:36.9,speed:5,accuracy:10,at:clock};
    await assert.rejects(event("parent","position",sample),/permission-denied/);
    await event("driver","position",sample);
    const live=async()=> (await event("parent","list")).trips[0].tracking;
    assert.equal((await live()).fix.source,"driver");
    assert.ok((await live()).stops[0].minutes>0);
    clock+=46000;
    assert.equal((await live()).stops[0].minutes,null);
    await event("attendant","position",{...sample,at:clock,lat:-1.30});
    assert.equal((await live()).fix.source,"attendant");
    assert.equal((await live()).stops[0].minutes,0);
    const board={trip,student,version:0,eventId:"board_once"};
    await assert.rejects(event("driver","board",board),/failed-precondition/);
    await event("attendant","board",board);
    await event("attendant","board",board);
    assert.equal((await event("driver","list")).trips[0].students.length,0);
    assert.equal((await call(first,"monitor")).trips[0].aboard,1);
    await event("attendant","waiting",{trip,student,version:1});
    const {deadlines}=require("./functions/src/trip-delivery");
    clock+=299999;
    await deadlines(db,clock);
    assert.equal((await event("headteacher","list")).trips[0].alerts.length,0);
    assert.ok((await event("coordinator","list")).trips[0].alerts.some(a=>a.type==="call_required"));
    await deadlines(db,++clock);
    assert.equal((await event("headteacher","list")).trips[0].alerts[0].type,"follow_plan");
    await event("attendant","endCheck",{trip});
    const incomplete=await control("pilotSummary");
    assert.equal(incomplete.summary.unresolved,1);
    assert.equal(incomplete.summary.adoption.numerator,1);
    assert.equal(incomplete.summary.app,1);
    assert.equal(incomplete.summary.feedback["Parent / ETA"].total,4);
    assert.equal(incomplete.summary.sms,1);
    assert.ok(!JSON.stringify(incomplete).includes(phones.parent));
    assert.ok(!JSON.stringify(incomplete).includes("Student A"));
    await event("attendant","missing",{trip,student,version:3});
    for(const role of ["coordinator","headteacher"])
      assert.ok((await event(role,"list")).trips[0].alerts.some(a=>a.type==="missing_child"));
    await assert.rejects(event("attendant","close",{trip,student,version:4}),/failed-precondition/);
    await assert.rejects(call(first,"finish",{id:active.id}),/failed-precondition/);
    await event("parent","safe",{trip,student,version:4});
    await assert.rejects(event("parent","close",{trip,student,version:5}),/failed-precondition/);
    await event("attendant","close",{trip,student,version:5});
    assert.equal(await live(),null);
    await call(first,"update",{id:active.id,delay:10});
    await call(first,"report",{bus:crew.bus,detail:"Mechanical problem"});
    const issue = (await call(first,"monitor")).incidents[0];
    await call(first,"acknowledge",{id:issue.id});
    await call(first,"resolve",{id:issue.id,resolution:"Checked and repaired"});
    await call(first,"update",{id:active.id,delay:5});
    await call(first,"finish",{id:active.id});
    const {summary:measured}=await call(first,"pilot");
    assert.equal(measured.accountability.value,100);
    assert.equal(measured.accuracy.value,100);
    assert.equal(measured.enquiries.value,100);
    await call(first,"import",{kind:"attendants",rows:[{name:"Replacement",phone:"0700000003"}]});
    await bind("attendant","254700000003");
    const substitute = (await call(first,"dashboard")).attendants.find(a=>a.id!==crew.attendant);
    await call(first,"dispatch",{...crew,attendant:substitute.id,remember:false});
    const next = await call(first,"dashboard");
    assert.equal(next.trips[0].temporary,true);
    assert.equal(next.buses[0].defaultAttendant,crew.attendant);
    const newBill=await call(first,"issueFee",{...invoiceData,term:"Test gateway",amount:1500});
    env.SAFIRI_PESAPAL_JSON=JSON.stringify({[first]:{...config,mode:"live"}});
    await assert.rejects(checkout("parent",{mode:"live",invoice:newBill.id}));
    env.SAFIRI_ENABLE_LIVE="yes";
    await checkout("parent",{mode:"live",invoice:newBill.id});
    statusCode=0;
    await verify(db,merchantRef,tracking,env,fake);
    const pendingRef=db.doc("fee_checkouts/"+merchantRef);
    assert.equal((await pendingRef.get()).get("status"),"created");
    statusCode=1;
    await Promise.all([verify(db,merchantRef,tracking,env,fake),verify(db,merchantRef,tracking,env,fake)]);
    const events=await inbox.where("checkout","==",merchantRef).get();
    assert.equal(events.size,1);
    await settle(db,events.docs[0].ref,clock);
    await verify(db,merchantRef,tracking,env,fake);
    assert.equal((await pendingRef.get()).get("status"),"posted");
    assert.equal((await call(first,"finance")).summary.net,5500);
    await control("configurePlan",{...settings,suspended:true});
    await assert.rejects(call(first,"issueFee",{...invoiceData,term:"Term 2 2027"}));
    assert.equal((await event("attendant","list")).trips.length,0);
    phones.attendant="254700000003";
    assert.equal((await event("attendant","list")).trips.length,1);
    assert.equal((await event("driver","list")).trips.length,1);
    await event("parent","absence",{student,period:"morning",from:"2027-02-01",until:"2027-02-07",weekly:true});
    assert.equal((await live()),null);
    const request=(await call(first,"dashboard")).absences[0];
    await call(first,"ackAbsence",{id:request.id});
    assert.equal((await event("parent","schedule")).absences[0].acknowledged,true);
  } finally { await deleteApp(app); }
});

test("clients cannot forge provider settlements, subscription changes, mail routes or transport receipts",async()=>{
  const school=newSchoolUser("schoolA");
  for(const path of ["schools/schoolA/pilot_participation/example","release_candidates/testbuild001","schools/schoolA/operations/pilot","fee_checkouts/demo","fee_checkout_locks/demo","verified_transport_settlements/demo","school_plans/schoolA","plan_receipts/demo",
      "report_schedules/schoolA","schools/schoolA/feeEntries/demo","schools/schoolA/fees/demo","schools/schoolA/costs/demo"]){
    await assertFails(school.doc(path).set({status:"verified",amount:100,email:"somebody@example.org"}));
    await assertFails(school.doc(path).get());
  }
});

test("pilot drill isolates 80 parent reads across four concurrent schools and restores an interrupted trip in the emulator",async()=>{
  const assert=require("node:assert/strict");
  const {initializeApp,deleteApp}=require("firebase-admin/app");
  const {getFirestore}=require("firebase-admin/firestore");
  const {rosterKey}=require("./functions/src/fleet-policy");
  const {handler}=require("./functions/src/school-trips");
  assert.match(process.env.FIRESTORE_EMULATOR_HOST||"",/^(localhost|127\.0\.0\.1):\d+$/);
  const app=initializeApp({projectId:PROJECT_ID},"pilot-drill");
  const db=getFirestore(app);
  try{
    const batch=db.batch(),users=new Map(),calls=[];
    const now=Date.parse("2027-02-01T06:00:00Z");
    const api=handler(db,{HttpsError:Error,now:()=>now,auth:{getUser:async uid=>({
      phoneNumber:users.get(uid),tokensValidAfterTime:"2025-01-01"})}});
    for(let n=0;n<4;n++){
      const schoolId="pilotSchool"+n;
      const profile={name:schoolId,ownerUid:schoolId,administrator:"Test admin"};
      batch.set(db.doc("schools/"+schoolId),profile);
      batch.set(db.doc("school_verifications/"+schoolId),{...profile,status:"approved"});
      for(let i=0;i<20;i++){
        const uid=schoolId+"parent"+i,phone="254710"+String(n*20+i).padStart(6,"0");
        users.set(uid,phone);
        batch.set(db.doc("school_roster/"+rosterKey(schoolId,phone,"parent")),
          {uid,phone,role:"parent",schoolId,active:true});
        const ride=schoolId+"trip"+i;
        batch.set(db.doc("schools/"+schoolId+"/trips/"+ride),{id:ride,state:"active",bus:ride,plate:"Test",date:"2027-02-01",
          students:[{id:uid,name:uid,guardian:phone,state:"expected",version:0,stop:"A"}],
          route:[{id:"A",name:"Gate",lat:-1.27,lng:36.9}],alerts:[],measuring:true,pilotStart:"2027-02-01"});
        calls.push(async()=>{
          const start=performance.now();
          const out=await api({auth:{uid,token:{phone_number:phone,auth_time:1800000000,firebase:{sign_in_provider:"phone"}}},
            data:{schoolId,role:"parent",action:"list"}});
          assert.deepEqual(out.trips.map(t=>t.id),[ride]);
          assert.deepEqual(out.trips[0].students.map(s=>s.id),[uid]);
          return performance.now()-start;
        });
      }
    }
    await batch.commit();
    const durations=[];
    for(let i=0;i<20;i+=5){
      const group=[0,1,2,3].flatMap(n=>calls.slice(20*n+i,20*n+i+5));
      durations.push(...await Promise.all(group.map(call=>call())));
    }
    durations.sort((a,b)=>a-b);
    console.log("Pilot emulator: 80 reads, 20 simultaneous requests across 4 schools, p95 ms",Math.round(durations[75]));
    const trip=db.doc("schools/pilotSchool0/trips/pilotSchool0trip0");
    const snapshot=(await trip.get()).data();
    const markers=db.collection("schools/pilotSchool0/pilot_participation");
    assert.equal((await markers.get()).size,20);
    const restored=db.doc("rehearsal/isolated/trips/restored");
    await restored.set(snapshot);
    await restored.update({students:[]});
    assert.equal((await restored.get()).get("students").length,0);
    await restored.set(snapshot);
    assert.deepEqual((await restored.get()).data(),snapshot);
    assert.deepEqual((await trip.get()).data(),snapshot);
    await calls[0]();
    assert.equal((await markers.get()).size,20);
  }finally{await deleteApp(app);}
});
