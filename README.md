# AlokPath (আলোকপাঠ): Bangla reading assistant for visually impaired users

An Android app that reads printed Bangla aloud. Everything runs on the phone.

## What it does now (version 1.12.0)

1. **Accessible upload flow**: take a photo of a page, open a picture, open a PDF (up to 60 pages), or type/paste text.
2. **OCR and reading-order review**: Tesseract 5 reads Bangla + English on the phone. The text is split into parts (paragraphs) in reading order, including two-column pages. Parts with low OCR confidence are marked "Check". You can edit, mark as checked, move up/down, join, or delete parts.
3. **Bangla speech playback**: the phone's own Bangla voice reads part by part. Play/Pause, Stop, Previous, Next, Repeat, Slower/Faster. If there's no Bangla voice, the app says so, offers "Install voice", and still shows the text.
4. **Bookmarks and keyboard navigation**: add, list, jump to and remove bookmarks. The app remembers where you stopped. Keys (not described in the help): Space play/pause, N next, P previous, R repeat, B bookmark, S stop, plus media keys.
5. **My documents**: listen, check and edit, rename, delete.

## Privacy

- No internet permission and no storage permission. The camera is used only on the photo screen.
- The microphone is used only after "কথা বলে চালান" is pressed. The phone's own speech service (usually Google's) turns the speech into words and may use the internet. The app keeps no recording.
- Photos taken in the app are deleted as soon as reading ends.
- Documents are stored as JSON files in the app's private folder and are excluded from backups.

## Known limits

- OCR is not always right. Unusual fonts, handwriting, tables, poor light and complex layouts can fail. The "Check" mark uses Tesseract's own confidence (below 70%); it is a hint, not an accuracy measure.
- PDFs are always read with OCR, even when they contain text (many Bangla PDFs use old font encodings that extract wrongly).
- Pause restarts the current part from its beginning when you press Play again.
- Speech quality depends on the Bangla voice installed on the phone.
- Not yet: support-worker and administrator roles, server/cloud parts from the blueprint, table structure.

## Code map

| Folder | What's in it |
|---|---|
| `model/` | `ReadingDocument` (documents, blocks, bookmarks, edit operations), `TextSplitter` |
| `data/` | `DocumentStore`: saves documents on the phone |
| `ocr/` | `BanglaOcr` (Tesseract), `ImageLoader` (photos and PDF pages) |
| `speech/` | `SpeechPlayer`: Bangla text-to-speech, part by part |
| `touch/` | Sounds and vibration for taps, and the tap rules of the home page |
| `voice/` | "কথা বলে চালান": pressing buttons by speaking |
| `camera/` | Advice while taking a photo |
| `ui/` | The screens: talking home page (GuidedTouch), Main, camera, Import, Review, Reader, Library, TypeText |

## Build

Open this folder in Android Studio and press Run, or run `gradlew assembleDebug`.
Unit tests: `gradlew testDebugUnitTest`.

The key that signs the released app (`app/compat.keystore`) is private and is not in this repository.
Without it, the app is signed with your own debug key, so a phone will not accept it as an update of the
released AlokPath. Raise `versionCode` in `app/build.gradle.kts` for every new APK.

AlokPath is still being tested. Its accessibility has not yet been validated with visually impaired users.
