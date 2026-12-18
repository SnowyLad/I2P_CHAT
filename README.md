# I2P Chat (Kotlin + Jetpack Compose)

Telegram-style Android messenger that runs entirely over I2P.

* **Public chat:** an IRC channel on an `.i2p` IRC server (plaintext, labelled as such).
* **Private chats:** direct I2P streams between two people who exchanged an invite (public key + address).
  Text, files (default max 15 MB) and voice notes. End-to-end encrypted on top of I2P's own encryption.
* **Background:** foreground service keeps the I2P session open. Outgoing items retry with backoff.
* **24-hour deletion:** every message, file and voice note older than the retention (default 24 h, editable) is deleted
  from the database and from disk, checked every 10 minutes and at start-up.
* **UI:** forum-inspired dark-first theme, persistent light/dark/system and accent choices, editable app display name,
  bubbles with ticks, hold-to-record voice with slide-to-cancel, waveform player, image previews, unread badges,
  message requests, Arabic (RTL) and English strings.
* **I2P browser:** the local HTTP proxy is probed with `http://notbob.i2p/` through an explicit
  `127.0.0.1` proxy connection before WebView proxy override is enabled. Remote navigation and resources are
  limited to `.i2p` hosts; file access is disabled and remote pages receive no JavaScript bridge.
* **Bookmarks:** `.i2p` URLs can be saved, searched locally, and opened in the proxy-only browser.

## Build status
GitHub Actions runs the unit tests and builds a debug APK on pushes and pull requests. The APK is an unsigned
debug artifact, not a Play Store release.

## You need an I2P router
This app is an I2P *client*; it does not embed a router. Install **i2pd** (Android) or Java I2P, enable **SAMv3**
(default port 7656), and keep it running. A router on another machine also works: set its address in Settings
(no tunnelling needed, unlike the earlier Rust prototype). First connection can take several minutes while tunnels build.

## How private chats work
1. Open *Add contact*, send your **invite** (`i2pchat://add?...`) to your friend by any means; paste theirs.
2. If only one side added the other, the first message arrives as a **request** (Accept / Block / Delete).
3. Every connection: both sides send an ephemeral X25519 key; the session key mixes ephemeral and static
   DH results (HKDF-SHA256), frames are ChaCha20-Poly1305 with counter nonces. Message ids make retries idempotent.
4. Compare the **fingerprint** (Settings / Add contact) with your friend by voice or in person. Invites travelling over
   an untrusted channel can be swapped by an attacker.

## Security notes (honest)
* The protocol is a custom Noise-style design built from standard primitives (BouncyCastle). **Get it reviewed**
  before relying on it for anything sensitive.
* Local data: message text and file names are AES-GCM encrypted with a key in the Android Keystore; identity key and I2P
  private keys are Keystore-wrapped. **Attachments and voice files are stored unencrypted** inside the app-private
  directory (protected by Android sandboxing, not by encryption).
* Android can still show a notification preview on an unlocked phone; lock-screen text is hidden.
* The public IRC channel is visible to the server and everyone in it. I2P hides IPs, not IRC metadata.
* Both peers must be online (and reachable through I2P) for delivery. There is no store-and-forward server by design.
  Undelivered messages retry for up to 8 attempts, then show a red icon you can tap to retry.
* `irc.postman.i2p` / `#i2p` are placeholder defaults. Set the server you actually use.

## Known limits / deferred
* No private group protocol or group chats. The existing E2E protocol is pairwise; it is retained unchanged.
* The app still has one public IRC room over SAM, not configurable local-TCP tunnel profiles, multiple rooms,
  or public/private profile management.
* Remote I2P address-index search is not enabled. The notbob homepage request only confirms that the configured
  endpoint speaks HTTP through the proxy; its search form/request mechanism has not been independently inspected.
  The browser's bookmark search only searches addresses saved on this device.
* Forums can be browsed and bookmarked through the I2P browser, but there is no remote forum account or posting
  backend, so the app does not claim to create forum topics or posts.
* No QR code (paste/share invites instead). Files only in private chats.
* Foreground service uses `specialUse`; some vendors (Xiaomi, Huawei, Samsung) still kill background apps:
  use the *battery* button in Settings and the vendor's auto-start/"don't optimise" lists.
* Notifications permission (Android 13+) is requested at start; without it the service still runs silently.
* The bespoke E2E handshake still needs independent cryptographic review before production use.

## Build
```
gradle testDebugUnitTest assembleDebug
```
Min SDK 26, target 34.

## Build without a computer (GitHub Actions)
1. Push a commit or open a pull request; `.github/workflows/build-apk.yml` builds the project from the repository root.
2. Open the successful Actions run and download `i2p-chat-debug-apk` from its artifacts.

The workflow uses JDK 17, Gradle 8.9, Android SDK 34, runs the focused unit tests, and builds a debug APK.
It does not create a signed Play Store release. Do not share your GitHub password or access token with anyone.


## Android Web interface
The Chats screen retains the bundled web interface, which opens `app/src/main/assets/index.html` through
AndroidX WebKit's `WebViewAssetLoader` at the appassets HTTPS origin.
The page talks only to a narrow `@JavascriptInterface` bridge for chat operations; it does not open
SAM sockets itself. The native Kotlin Engine remains the only component that connects to i2pd.

The separate I2P browser uses AndroidX WebKit's proxy override to route WebView requests through the configured
local HTTP proxy (`127.0.0.1`, default port `4444`). It fails closed if the proxy does not return a usable HTTP
response for notbob.i2p through that explicit loopback proxy. It accepts only HTTP(S) `.i2p` navigation, blocks other remote
hosts, disables file access, and does not expose the chat JavaScript bridge to remote content. Local bookmarks
are stored on-device in the chat database.

Default local i2pd Android settings:
- SAM host: `127.0.0.1`
- SAM TCP port: `7656`
- SAM negotiation: `HELLO VERSION MIN=3.1 MAX=3.1` (conservative i2pd compatibility)
- Destination key generation requests Ed25519 signature type 7.

The standalone `web-ui/index.html` is a visual/demo fallback when opened outside Android. Browser
security prevents a normal website from opening raw TCP sockets to `127.0.0.1:7656`; real network
operations require the Android WebView bridge or a separately secured native gateway.

Security note: the bundled WebView bridge is intentionally restricted to the bundled appassets
origin and exposes only specific chat operations. Do not load untrusted pages in this WebView.
The custom E2E handshake in `Crypto.kt` remains a bespoke protocol and still requires independent
cryptographic review before production use.
