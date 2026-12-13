# Pocket Ledger

Private, Android-first personal expense tracker. The app keeps transactions and analysis on-device and does not initiate UPI payments or ask for banking credentials.

## Current app slice

- Kotlin, Jetpack Compose, Room, and encrypted SQLite storage (SQLCipher key protected with Android Keystore).
- Manual expense and income entry, local category totals, previous-month comparison, editable next-month category limits, transaction review/editing, and CSV export.
- Monthly income and savings-goal settings, recurring bill tracking, and editable per-category suggestions based on up to three months of prior spending.
- Local import preview for CSV, Excel `.xlsx`, and text-based PDF statement files. Scanned/image-only PDFs are not OCRed. Imported transactions are marked unreviewed; the parser reports unreadable rows and warns about likely duplicates.
- Optional notification listener that processes matching Paytm package notifications only after notification access is explicitly enabled in Android settings.
- Optional LiteRT-LM summaries. Select a compatible `.litertlm` file in Settings; the model is copied into app-private storage and inference runs locally only when requested.

The notification listener, PDF/XLSX parsers, database encryption, model runtime, and Android UI have not been compiled or exercised in this workspace: Android SDK Platform 37 is not installed, and the wrapper’s Gradle 9.3.1 distribution is not cached here.

## Build setup

Open this folder as a Gradle Android project in Android Studio, install Android SDK Platform 37 and Build Tools 36, and use JDK 17 or newer. The project targets Android API 35 and supports API 24 and newer. From a terminal, run `./gradlew assembleDebug` to build the debug APK. The first Gradle sync requires access to Gradle services, Google Maven, and Maven Central to fetch the toolchain and dependencies.

## Importing Paytm statements

In Paytm, open **Balance & History**, download a UPI statement, and select the downloaded PDF or Excel file in the app. The importer handles text-based PDF and `.xlsx` exports; CSV is also supported. Always review the parsed rows because statement layouts can vary. Files are read through Android’s document picker and are not retained after parsing.

## Optional local model

The app does not download model weights itself. Download a LiteRT-LM `.litertlm` model file separately, then choose it from Settings. The first model to try is [Gemma 4 E2B IT for LiteRT-LM](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm); if the phone cannot run it smoothly, test [Gemma 3n E2B IT for LiteRT-LM](https://huggingface.co/google/gemma-3n-E2B-it-litert-lm). Model availability and access conditions are controlled by the model hosts. Check available storage before copying a multi-gigabyte file.

The app calculates totals and budget figures itself. The model receives aggregated monthly figures and can explain them or suggest a next-month plan; its text does not edit saved budgets or transactions.

## Privacy notes

- No cloud sync or network permission is included in the app manifest.
- The transaction database is encrypted with SQLCipher. Its random passphrase is wrapped by an Android Keystore AES-GCM key.
- Notification access is optional and can expose notification content to the app. The service checks only Paytm package names and stores a transaction only when it finds a currency amount and payment-related text.
- Imported statement files are parsed locally. Avoid importing statements from sources you do not trust.
- Removing app data removes the local ledger and installed model. CSV export is user-selected and written only to the destination chosen in Android’s system picker.

## Later work

The plan’s remaining items include first-run onboarding, stronger merchant matching and per-row duplicate resolution, recurring bill editing, additional trend and budget scenarios, selectable notification sources, one-tap model download and 8 GB device benchmarking, and broader hardening. Direct bank connectivity remains out of scope until a supported consent-based provider is identified.
