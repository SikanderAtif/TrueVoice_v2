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

  // Only ever touches the caller's own account; keeps any other claims they already have.
  const user = await admin.auth().getUser(decoded.uid);
  const claims = user.customClaims || {};
  if (claims.role !== "authenticated") {
    await admin.auth().setCustomUserClaims(decoded.uid, { ...claims, role: "authenticated" });
  }
  return res.status(200).json({ ok: true });
}
