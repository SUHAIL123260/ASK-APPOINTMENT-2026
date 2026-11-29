const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_uid_1";
const ADMIN_EMAIL = "sapathahmad@gmail.com";
const PARTNER_UID = "partner_uid_1";
const OTHER_UID = "other_uid_2";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastTime(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
}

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
  }
});

test("Unauthenticated user: denied across all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("app_settings").doc("global").get());
  await assertFails(unauthDb.collection("csc_partners").get());
  await assertFails(unauthDb.collection("appointments").get());
  await assertFails(unauthDb.collection("commission_payments").get());
  await assertFails(
    unauthDb.collection("appointments").doc("app_1").set({
      partnerUid: PARTNER_UID,
      partnerId: "CSC2045",
      customerName: "Test",
    })
  );
});

test("Email spoofing test: unverified admin email is denied admin access", async () => {
  const spoofAdminDb = testEnv
    .authenticatedContext("spoof_uid", {
      email: ADMIN_EMAIL,
      email_verified: false,
    })
    .firestore();

  const now = pastTime();
  await assertFails(
    spoofAdminDb.collection("app_settings").doc("global").set({
      centreName: "Spoof Centre",
      centreAddress: "",
      centrePhone: "",
      centreEmail: "",
      commissionAmount: 100,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(spoofAdminDb.collection("appointments").get());
});

test("Admin lifecycle: manages settings, partners, and commission payments", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  const created = pastTime(10000);
  await assertSucceeds(
    adminDb.collection("app_settings").doc("global").set({
      centreName: "ASK Aadhaar Seva Kendra",
      centreAddress: "Main Road",
      centrePhone: "9876543210",
      centreEmail: "help@ask.in",
      commissionAmount: 100,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    adminDb.collection("csc_partners").doc("CSC2045").set({
      partnerId: "CSC2045",
      name: "Arif",
      cscName: "Razvi Jan Seva Kendra",
      password: "pass123",
      active: true,
      ownerUid: "",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject partner creation when document contains redundant @DocumentId `id` or ghost field
  await assertFails(
    adminDb.collection("csc_partners").doc("CSC2046").set({
      id: "CSC2046",
      partnerId: "CSC2046",
      name: "Test",
      cscName: "Test CSC",
      password: "pass",
      active: true,
      ownerUid: "",
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Partner claiming & isolation: valid claim succeeds; hijack or list-all fails", async () => {
  const created = pastTime(20000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("csc_partners").doc("CSC2045").set({
      partnerId: "CSC2045",
      name: "Arif",
      cscName: "Razvi Jan Seva Kendra",
      password: "pass123",
      active: true,
      ownerUid: "",
      createdAt: created,
      updatedAt: created,
    });
  });

  const partnerDb = testEnv
    .authenticatedContext(PARTNER_UID, {
      email: "arif@gmail.com",
      email_verified: true,
    })
    .firestore();
  const otherDb = testEnv
    .authenticatedContext(OTHER_UID, {
      email: "other@gmail.com",
      email_verified: true,
    })
    .firestore();

  // Unfiltered list of partners must fail for non-admin
  await assertFails(partnerDb.collection("csc_partners").get());

  // Wrong password or tampering active/name during claim must fail
  await assertFails(
    partnerDb.collection("csc_partners").doc("CSC2045").update({
      ownerUid: PARTNER_UID,
      name: "Hijacked",
      updatedAt: pastTime(5000),
    })
  );
  await assertFails(
    partnerDb.collection("csc_partners").doc("CSC2045").update({
      ownerUid: PARTNER_UID,
      password: "wrong",
      updatedAt: pastTime(5000),
    })
  );

  // Valid claim updates ONLY ownerUid and updatedAt
  await assertSucceeds(
    partnerDb.collection("csc_partners").doc("CSC2045").update({
      ownerUid: PARTNER_UID,
      updatedAt: pastTime(5000),
    })
  );

  // Another user cannot read or re-claim an already-claimed partner
  await assertFails(otherDb.collection("csc_partners").doc("CSC2045").get());
  await assertFails(
    otherDb.collection("csc_partners").doc("CSC2045").update({
      ownerUid: OTHER_UID,
      updatedAt: pastTime(1000),
    })
  );

  // Scoped partner query succeeds
  await assertSucceeds(
    partnerDb
      .collection("csc_partners")
      .where("ownerUid", "==", PARTNER_UID)
      .get()
  );
});

test("Auto-approved appointment creation, PII isolation, and Admin reschedule", async () => {
  const created = pastTime(30000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("csc_partners").doc("CSC2045").set({
      partnerId: "CSC2045",
      name: "Arif",
      cscName: "Razvi Jan Seva Kendra",
      password: "pass123",
      active: true,
      ownerUid: PARTNER_UID,
      createdAt: created,
      updatedAt: created,
    });
    await db.collection("csc_partners").doc("CSC9999").set({
      partnerId: "CSC9999",
      name: "Suspended",
      cscName: "Old CSC",
      password: "pass",
      active: false,
      ownerUid: OTHER_UID,
      createdAt: created,
      updatedAt: created,
    });
  });

  const partnerDb = testEnv
    .authenticatedContext(PARTNER_UID, {
      email: "arif@gmail.com",
      email_verified: true,
    })
    .firestore();
  const otherDb = testEnv
    .authenticatedContext(OTHER_UID, {
      email: "other@gmail.com",
      email_verified: true,
    })
    .firestore();
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  const validAppPayload = {
    partnerUid: PARTNER_UID,
    partnerId: "CSC2045",
    cscPartnerName: "Arif",
    cscCentreName: "Razvi Jan Seva Kendra",
    appointmentId: "ASK-2026-1001",
    tokenNumber: "T-001",
    customerName: "Imran Ali",
    mobileNumber: "9876543210",
    aadhaarMasked: "XXXX-XXXX-1234",
    fatherHusbandName: "Rashid Ali",
    dob: "10-01-1992",
    gender: "Male",
    village: "Indore",
    address: "MG Road, Indore",
    pinCode: "452001",
    serviceType: "Mobile Update",
    cscStampPath: "csc_stamp_path",
    status: "APPROVED",
    appointmentDate: "30-11-2026",
    appointmentTime: "10:30 AM",
    qrCodeData: "ASK-2026-1001|T-001|Imran Ali|Mobile Update|30-11-2026|10:30 AM|Razvi Jan Seva Kendra",
    createdAt: pastTime(5000),
    updatedAt: pastTime(5000),
  };

  // Valid auto-approved creation succeeds
  await assertSucceeds(
    partnerDb.collection("appointments").doc("app_1001").set(validAppPayload)
  );

  // Suspended partner cannot create appointment
  await assertFails(
    otherDb.collection("appointments").doc("app_bad_1").set({
      ...validAppPayload,
      partnerUid: OTHER_UID,
      partnerId: "CSC9999",
    })
  );

  // Future timestamp rejected
  await assertFails(
    partnerDb.collection("appointments").doc("app_bad_2").set({
      ...validAppPayload,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Cross-user PII read & unfiltered list rejected
  await assertFails(otherDb.collection("appointments").doc("app_1001").get());
  await assertFails(otherDb.collection("appointments").get());

  // Partner's scoped query succeeds
  await assertSucceeds(
    partnerDb
      .collection("appointments")
      .where("partnerUid", "==", PARTNER_UID)
      .get()
  );

  // Terminal state locking: partner cannot mutate approved appointment
  await assertFails(
    partnerDb.collection("appointments").doc("app_1001").update({
      appointmentTime: "11:00 AM",
      updatedAt: pastTime(1000),
    })
  );

  // Admin can list all and reschedule appointment
  await assertSucceeds(adminDb.collection("appointments").get());
  await assertSucceeds(
    adminDb.collection("appointments").doc("app_1001").update({
      appointmentDate: "01-12-2026",
      appointmentTime: "11:30 AM",
      updatedAt: pastTime(1000),
    })
  );

  // Admin records commission payment
  await assertSucceeds(
    adminDb.collection("commission_payments").doc("pay_1").set({
      partnerUid: PARTNER_UID,
      partnerId: "CSC2045",
      amount: 100,
      referenceId: "TXN123456",
      remarks: "Commission Paid",
      createdAt: pastTime(500),
      updatedAt: pastTime(500),
    })
  );
  await assertSucceeds(
    partnerDb
      .collection("commission_payments")
      .where("partnerUid", "==", PARTNER_UID)
      .get()
  );
  await assertFails(otherDb.collection("commission_payments").get());
});
