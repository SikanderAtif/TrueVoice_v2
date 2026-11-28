# TrueVoice — VoIP calling with real-time deepfake-voice detection (Android / Kotlin)

Peer-to-peer VoIP (WebRTC, Opus, DTLS-SRTP end-to-end encrypted media) that streams the **remote party's
decoded voice** to your AI server and shows a live warning when your model flags a deepfake.

Open the folder in Android Studio (Koala or newer, JDK 17) → Sync → Run. minSdk 26, targetSdk 35.

## Configure (`app/build.gradle.kts` → `defaultConfig`)
| Field | Meaning |
|---|---|
| `DETECT_URL` | `wss://` endpoint of your deepfake-detection model server |
| `PIN_HOST`, `CERT_PIN` | OkHttp certificate pin (`sha256/…`). Leave `CERT_PIN` empty only in dev. |

Cleartext traffic is disabled (manifest + network security config), TLS 1.2+ only.

## Local configuration and credentials
- `local.properties` is machine-local and ignored by Git. Keep TURN relay URLs, usernames, and credentials there.
- Keep Firebase Admin service-account JSON in the `FIREBASE_SERVICE_ACCOUNT` environment variable in Vercel; do not commit it or put it in `google-services.json`.
- `vercel-push-sender/.env.local` is ignored for local development. Configure production secrets in the Vercel project settings.
- `app/google-services.json` contains Firebase client configuration used by the Android app; it is not a service-account key.

## Accounts (Firebase, free Spark plan)
- **Sign up / sign in**: Firebase Auth email + password. Users must click the **email verification link** before
  they can continue (also enforced in Firestore rules via `email_verified`). Password reset is via email link.
- **Unique user ID**: the Firebase `uid`. This is what signaling routes on.
- **Unique display name** (3–20 chars, `A-Z a-z 0-9 _ .`, case-insensitive): reserved in a Firestore transaction as
  `usernames/{lowercase}` + `users/{uid}`. `firestore.rules` makes a taken name impossible to claim.
- **Search**: prefix search on display names from the home screen; tap **Call** on a result.
- Requires `app/google-services.json`. Deploy rules with `npx -y firebase-tools@latest deploy --only firestore:rules`.

## Architecture
```
MainActivity (Compose UI) ── CallManager ──┬─ SignalingClient  (Firestore inbox, real-time listener)
                                           ├─ WebRTC PeerConnection (audio only, Opus, SRTP)
CallService (foreground, microphone)       └─ DeepfakeDetector (wss, PCM16 16 kHz mono, verdicts back)
SecureStore (EncryptedSharedPreferences: consent record, settings)
AuthRepository / UserDirectory (Firebase Auth + Firestore: account, verification, unique display names, search)
```
The audio tap is an `AudioTrackSink` on the remote WebRTC audio track → exactly what the user hears
(remote voice only). It is downmixed/resampled to 16 kHz mono and sent in 100 ms binary frames from a
bounded queue (oldest dropped under congestion, so the audio thread never blocks).

## Privacy model, notices & permissions
1. **First launch** – privacy screen: plain-language description of what is sent where and that audio is analysed live
   and never stored; explicit opt-in switch (default OFF) + acknowledgment checkbox. Stored with version + timestamp
   (`SecureStore.CONSENT_VERSION`; bump it to re-prompt users after policy changes).
2. **Runtime permissions** – `RECORD_AUDIO` (re-requested at call/answer time if denied) and `POST_NOTIFICATIONS`
   (Android 13+), each explained before the system dialog.
3. **Analysis is each user's own choice, independent of the other party:**
   - Caller: analyses the callee when the home-screen "Deepfake detection" setting is ON.
   - Callee: **Answer with analysis** turns analysis ON for that call, **Answer without analysis** turns it OFF for that call.
   - Declining analysis only turns off *your own* analysis; the other party can still analyse you.
4. **Notice (not consent)** – `offer/answer.analysisActive` tells the other party that your app is analysing the call.
   The callee sees it on the incoming-call screen, the caller sees it during the call.
5. **In-call banner** – analysing / clear / suspicious / **unavailable (not protected)** / off + reason.
   Suspicious → red banner + vibration.

## Signaling (Firestore, no server)
Each message is a doc in `inbox/{recipientUid}/msgs` = `{from, type, body: "<JSON below>", createdAt}`.
Rules force `from` = sender's uid and `createdAt` = server time; the recipient consumes (deletes) each message.
Messages older than 60 s are ignored. No TURN server yet: STUN only (see Known gaps).

### Message bodies
Client → server (server relays to `to`, adding `from`):
```json
{"type":"offer",  "to":"bob",   "callId":"uuid","sdp":"…","analysisActive":true}
{"type":"answer", "to":"alice", "callId":"uuid","sdp":"…","analysisActive":false}
{"type":"ice",    "to":"bob",   "callId":"uuid","sdpMid":"0","sdpMLineIndex":0,"candidate":"candidate:…"}
{"type":"hangup", "to":"bob",   "callId":"uuid"}
{"type":"reject", "to":"alice", "callId":"uuid","reason":"busy"}   // reason optional
```
Auth: `Authorization: Bearer <Firebase ID token>` on the WebSocket upgrade (signaling and detection).
The server must verify it with the Firebase Admin SDK (`verifyIdToken`, free), reject `email_verified != true`,
and use the token's `uid` as the user's identity (`from`, routing `to`). Tokens expire hourly; the app fetches a
fresh one on every reconnect. Without TURN config the app uses public STUN only.

## Detection protocol (`DETECT_URL`, WebSocket)
1. App → server, text: `{"type":"start","callId":"…","peer":"bob","encoding":"pcm_s16le","sampleRate":16000,"channels":1,"consentVersion":1,"peerNotified":true}`
2. App → server, binary: continuous 3200-byte frames (100 ms of PCM16-LE).
3. Server → app, text, **at least every ~2 s** (heartbeat even when nothing changed):
   `{"type":"verdict","deepfake":false,"score":0.07}`  — `score` 0..1; set `deepfake:true` when you want the alert.
   If nothing arrives for 10 s the app shows "analysis unavailable" (fail-visible, not fail-silent).
4. App → server on hangup: `{"type":"end"}`.
Server-side you should also validate the bearer token, verify that `callId` belongs to a call this user is
actually in, and enforce your retention policy.

## Known gaps / next steps
- **Incoming calls when the app process is dead** need FCM high-priority data messages (not included — needs your
  `google-services.json`). Today incoming calls work while the app is running/connected.
- ICE restart for Wi-Fi ↔ cellular handover; Bluetooth headset routing (`BLUETOOTH_CONNECT`).
- Add a launcher icon. Get legal review: analysing another person's voice without their consent can still fall under
  data-protection and call-interception laws (e.g. GDPR, US two-party-consent states) even when nothing is stored.
- "Never recorded or stored" is a promise the app text makes; your detection server must actually guarantee it.
- This project was written without an Android SDK in the authoring environment, so it has not been compiled.
  Expect to fix a few small compile issues on first sync.
