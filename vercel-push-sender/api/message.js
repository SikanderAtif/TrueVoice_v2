const admin = require("firebase-admin");

// Initialize Firebase Admin exactly once
if (!admin.apps.length) {
  try {
    const serviceAccount = JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT);
    admin.initializeApp({
      credential: admin.credential.cert(serviceAccount)
    });
  } catch (error) {
    console.error("Failed to initialize Firebase Admin:", error);
  }
}

export default async function handler(req, res) {
  if (req.method !== "POST") return res.status(405).json({ error: "POST only" });

  const header = req.headers.authorization || "";
  const idToken = header.startsWith("Bearer ") ? header.slice(7) : null;
  if (!idToken) return res.status(401).json({ error: "Missing token" });

  let decoded;
  try {
    decoded = await admin.auth().verifyIdToken(idToken);
  } catch {
    return res.status(401).json({ error: "Invalid token" });
  }
  if (!decoded.email_verified) return res.status(403).json({ error: "Email not verified" });

  const body = typeof req.body === "string" ? JSON.parse(req.body || "{}") : (req.body || {});
  const { recipientUid, messageId, text } = body;
  if (typeof recipientUid !== "string" || typeof messageId !== "string" || typeof text !== "string" ||
      !recipientUid || !messageId || !text || recipientUid === decoded.uid) {
    return res.status(400).json({ error: "Bad request" });
  }

  const db = admin.firestore();
  const [friendDoc, senderDoc, tokenDoc] = await Promise.all([
    db.doc(`users/${recipientUid}/friends/${decoded.uid}`).get(),
    db.doc(`users/${decoded.uid}`).get(),
    db.doc(`pushTokens/${recipientUid}`).get(),
  ]);
  if (!friendDoc.exists) return res.status(403).json({ error: "Not friends" });

  const token = tokenDoc.exists ? tokenDoc.get("token") : null;
  if (!token) return res.status(200).json({ ok: true, delivered: false });   // recipient has no device registered

  try {
    await admin.messaging().send({
      token,
      // Data-only + high priority: the app builds the notification itself, even when it was closed.
      data: {
        type: "message",
        fromUid: decoded.uid,
        fromName: senderDoc.get("displayName") || "New message",
        messageId: messageId.slice(0, 64),
        text: text.slice(0, 300),
        sentAt: String(Date.now()),
      },
      android: { priority: "high", ttl: 24 * 60 * 60 * 1000 },
    });
  } catch (e) {
    if (e.code === "messaging/registration-token-not-registered") {
      await db.doc(`pushTokens/${recipientUid}`).delete().catch(() => {});
      return res.status(200).json({ ok: true, delivered: false });
    }
    return res.status(500).json({ error: "Push failed" });
  }
  return res.status(200).json({ ok: true, delivered: true });
}
