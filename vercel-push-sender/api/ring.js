const admin = require("firebase-admin");

// Initialize Firebase Admin exactly once
if (!admin.apps.length) {
  try {
    // Vercel environment variables are strings; parse the JSON key.
    const serviceAccount = JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT);
    admin.initializeApp({
      credential: admin.credential.cert(serviceAccount)
    });
  } catch (error) {
    console.error("Failed to initialize Firebase Admin:", error);
  }
}

/**
 * TrueVoice push sender (Vercel Serverless Function)
 * Expects a POST request with an Authorization header (Firebase ID token)
 * Body: { calleeUid, callId }
 */
export default async function handler(req, res) {
  // We only accept POST requests
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }

  const authHeader = req.headers.authorization;
  if (!authHeader || !authHeader.startsWith("Bearer ")) {
    return res.status(401).json({ error: "Missing or invalid Authorization header" });
  }

  const idToken = authHeader.split("Bearer ")[1];
  const { calleeUid, callId } = req.body;

  if (!calleeUid) {
    return res.status(400).json({ error: "Missing calleeUid" });
  }

  try {
    // 1. Verify the caller (this proves who is making the request)
    const decodedToken = await admin.auth().verifyIdToken(idToken);
    const callerUid = decodedToken.uid;

    const db = admin.firestore();

    // 2. Fetch the caller's profile and callee's push token in parallel
    const [callerSnap, tokenSnap] = await Promise.all([
      db.doc(`users/${callerUid}`).get(),
      db.doc(`pushTokens/${calleeUid}`).get()
    ]);

    const callerName = callerSnap.get("displayName") || "Unknown caller";
    const token = tokenSnap.get("token");

    if (!token) {
      return res.status(200).json({ message: "Callee has no push token; skipping." });
    }

    // 3. Send the high-priority push notification
    await admin.messaging().send({
      token,
      data: {
        type: "call",
        callerUid: callerUid,
        callerName,
        callId: callId || ""
      },
      android: { priority: "high", ttl: 30 * 1000 } // Drops if not delivered in 30s
    });

    return res.status(200).json({ success: true });

  } catch (error) {
    console.error("Error sending push:", error);

    // If the token is dead, clean it up
    if (error.code === "messaging/registration-token-not-registered" ||
        error.code === "messaging/invalid-registration-token") {
      try {
        await admin.firestore().doc(`pushTokens/${calleeUid}`).delete();
      } catch (e) {
        console.error("Failed to delete stale token:", e);
      }
      return res.status(200).json({ message: "Stale token deleted." });
    }

    return res.status(500).json({ error: "Internal server error" });
  }
}