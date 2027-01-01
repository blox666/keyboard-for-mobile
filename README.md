<p align="center">
  <img src="assets/quickkeys_icon_512.png" alt="QuickKeys Icon" width="128" />
</p>

# QuickKeys — Keyboard for Mobile

A fast, customizable Android keyboard built with Kotlin & Jetpack Compose.

## Download & Install (Latest APK)

**[Download the latest APK from Releases](https://github.com/blox666/keyboard-for-mobile/releases/latest)**

1. Download `QuickKeys-vX.Y.apk` on your Android phone.
2. Tap it to install (allow *Install unknown apps* if prompted).
3. Open **QuickKeys**, tap **1. Manage Keyboards** → enable **QuickKeys**, then tap **2. Switch Keyboard**.

Once installed, QuickKeys **automatically checks GitHub Releases once a day** when you open the app (or tap **Check** in the Setup card anytime) and opens the latest GitHub Release download link in your browser in one tap.

## Features

- **Fast typing engine:** Multi-touch `FastKeyboardView` with smart autocorrect, slang/shortcut protection, persistent word & sentence learning, and long-press suggestion deletion.
- **Dictionary:** Nearly 30,000 English, modern chat, tech, and Indian-English words.
- **Numeric Dialpad & Auto-Enter OTP:** Automatically opens on phone, number, PIN, and OTP fields in apps & websites (plus 1-tap dialpad icon on the top bar), with **1-tap clipboard Auto-Enter OTP** (no Notification Access required).
- **Themes & Live Backgrounds:** Built-in animated themes (`Aurora`, `Cyber`, `Lava`, `Galaxy`, `RGB Wave`, `Matrix`, `Fireflies`), custom **2- or 3-color spectrum animated gradients**, **Photo/GIF** upload, and **muted looping Video** upload.
- **Emoji Panel:** Continuous smooth scrolling across 1,650+ emojis (including all 254 country & territory flags) with auto-hiding of unsupported split ZWJ glyphs.
- **Stickers, GIFs & Memes:** Saved local stickers, GitHub online sticker packs, and live KLIPY search via Cloudflare Worker proxy.
- **Clipboard History & Tools:** 10-item history with pinning, wide collection of fun Unicode fonts, offline translation, voice typing, quick Google search overlay, and **70%–160%** keyboard height scaling.

## How to Push Changes & Publish an Update

Whenever you edit the app:

1. **Bump the version** in `app/build.gradle.kts` (e.g., `versionCode = 2`, `versionName = "1.1"`).
2. **Commit & push a version tag:**
   ```powershell
   git add -A
   git commit -m "Describe your update"
   git push origin main
   git tag v1.1
   git push origin v1.1
   ```
3. **GitHub Actions automatically** runs unit tests, builds `QuickKeys-v1.1.apk`, and publishes a new GitHub Release. Installed apps will detect **`v1.1`** automatically on the next daily check!

*(Tip: To sign release APKs with a permanent key so updates always install seamlessly over older builds, add `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` under **Repository Settings → Secrets and variables → Actions**.)*

## Privacy

- No API keys are bundled in this repository or APK.
- **No sensitive permissions:** Does **not** request `BIND_NOTIFICATION_LISTENER_SERVICE`, `READ_SMS`, `RECEIVE_SMS`, or `REQUEST_INSTALL_PACKAGES`.
- **Auto-Enter OTP** only reads a copied OTP from your clipboard after you explicitly tap the button.
- Passwords, emails, URLs, and numeric fields never record learning data or send text to AI.
