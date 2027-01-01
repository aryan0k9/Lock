<img src="docs/logo.svg" width="120" alt="Lock logo">

# Lock

An Android app (8.0 and up) that hides photos, videos and files behind a PIN.

- Each hidden file is encrypted with AES-256-GCM, given a random name and kept in the app's private storage.
- The original is deleted only after the encrypted copy has been read back and verified.
- Photos and videos open inside the app. "Unhide" puts a file back where it was.

**If you forget the PIN, the hidden files cannot be recovered.** Unhide everything before uninstalling.

## Build

Needs JDK 17 and the Android SDK.

    ./gradlew assembleDebug
