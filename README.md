<img src="docs/logo.svg" width="120" alt="Lock logo">

# Lock

An Android app that hides photos, videos and files behind a PIN. Works on Android 8.0 and up.

**[Download Lock.apk](https://github.com/aryan0k9/Lock/releases/latest/download/Lock.apk)** · [हिंदी में निर्देश](#हिंदी)

> **Read this first**
> - If you forget the PIN, nobody can recover the hidden files.
> - Unhide everything before you uninstall Lock or reset the phone. Otherwise the hidden files are deleted.

## Install

1. On your phone, download `Lock.apk` from the link above and open it.
2. If Android asks, allow your browser or file manager to install unknown apps. Play Protect may show a warning because the app is not from the Play Store.
3. Open Lock, choose a PIN (4 to 12 digits) and enter it again.
4. Tap **Hide**, then **Open settings**, and turn on **All files access** for Lock. Without it, Lock cannot remove the originals. On Android 10 and older, tap **Allow** instead.

To update, install the newer `Lock.apk` over the old one. Your PIN and hidden files stay.

## Use

| To do this | Do this |
|---|---|
| Hide files | Tap **Hide**, pick from Photos, Videos or Files, then tap **Hide** at the bottom |
| View a file | Tap it. Photos and videos open inside Lock |
| Put a file back | Open it and tap **Unhide**. It returns to its old folder |
| Select several | Press and hold one, then tap the others |
| Delete forever | Open or select it, then tap the bin icon |
| Change the PIN | Tap the key icon at the top |

Lock locks itself as soon as you leave it. After 5 wrong PINs you have to wait before trying again.

## Good to know

- Try it with one or two unimportant photos first.
- Copies elsewhere are not hidden: Google Photos or OneDrive backups, and files already sent on WhatsApp.
- PDFs and other documents open in another app, which may keep its own copy.
- Keep Lock open while it is hiding or unhiding large files.
- There is no iPhone version.

## How it works

Each file is encrypted with AES-256-GCM, given a random name without an extension, and kept in the app's private storage. The original is deleted only after the encrypted copy has been read back and verified. The key is protected by your PIN and by the phone's Keystore. The app has no internet permission.

## हिंदी

**[Lock.apk डाउनलोड करें](https://github.com/aryan0k9/Lock/releases/latest/download/Lock.apk)** (Android 8.0 या ऊपर)

> **पहले यह पढ़ें**
> - PIN भूल गए तो छिपी फाइलें कोई वापस नहीं ला सकता।
> - ऐप uninstall या फोन reset करने से पहले सब कुछ “वापस लाएँ”, वरना छिपी फाइलें मिट जाएँगी।

### Install कैसे करें

1. फोन में ऊपर के link से `Lock.apk` डाउनलोड करके खोलें।
2. Android पूछे तो “unknown apps” install करने की अनुमति दें। Play Protect चेतावनी दे सकता है, क्योंकि ऐप Play Store से नहीं है।
3. Lock खोलें, 4 से 12 अंक का PIN चुनें और वही दोबारा डालें।
4. **छिपाएँ** दबाएँ, फिर **सेटिंग खोलें**, और Lock के लिए **All files access** चालू करें। Android 10 या पुराने फोन में बस **Allow** दबाएँ।

नया version पुराने के ऊपर ही install करें। PIN और छिपी फाइलें बनी रहेंगी।

### इस्तेमाल कैसे करें

- **छिपाना:** **छिपाएँ** दबाएँ, फोटो, वीडियो या फाइलें चुनें, फिर नीचे **छिपाएँ** दबाएँ।
- **देखना:** फाइल पर tap करें। फोटो और वीडियो ऐप के अंदर ही खुलते हैं।
- **वापस लाना:** फाइल खोलकर **वापस लाएँ** दबाएँ। वह अपने पुराने फोल्डर में लौट आएगी।
- **कई फाइलें चुनना:** एक को दबाकर रखें, फिर बाकी पर tap करें।
- **PIN बदलना:** ऊपर चाबी के निशान पर tap करें।

### ध्यान रखें

- पहले एक-दो मामूली फोटो से आज़माएँ।
- Google Photos या OneDrive के backup और WhatsApp पर भेजी हुई copy इससे नहीं छिपती।
- बड़ी फाइल छिपाते या वापस लाते समय ऐप खुला रखें।
- iPhone के लिए यह ऐप नहीं है।

## Build from source

Needs JDK 17 and the Android SDK.

    ./gradlew assembleDebug
