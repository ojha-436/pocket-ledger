# Personal Expense Tracker — Product and Implementation Plan

## Summary

Build a private, Android-only personal expense tracker for reviewing spending, understanding expense categories, and planning a budget for the next month. Transaction records and analysis stay on the device. A local language model explains summaries and offers budget suggestions; deterministic app logic handles financial totals.

The first version supports Paytm UPI statement imports and optional Android transaction notifications. It does not initiate payments or connect directly to bank accounts.

## Goals and v1 Scope

- Import personal transaction history and maintain a searchable, editable ledger.
- Categorize expenses and summarize monthly spending by category, merchant, and payment source.
- Let the user set income, recurring expenses, savings goals, and category budgets.
- Generate a monthly plain-language summary and an editable next-month budget suggestion.
- Work offline after the optional model has been downloaded.

Out of scope for v1: payment initiation, automatic transfers, shared accounts, cloud sync, account login, and direct bank or UPI account access.

## Product Experience

1. **Setup:** Choose INR and the first day of the budgeting month; optionally enter monthly income, fixed expenses, savings goals, and preferred category limits. These values can be skipped or edited later.
2. **Import and review:** Import a statement or enable transaction notifications. Show a preview with parsed fields, duplicates, uncertain categories, and excluded transaction statuses before saving.
3. **Dashboard:** Show this month’s spending, budget remaining, category breakdown, recent transactions, and changes from the previous month.
4. **Transaction ledger:** Search and filter by date, category, merchant, amount, payment source, and status. Allow edits to merchant, category, notes, and inclusion in budget totals.
5. **Monthly review:** Present totals and category trends, then explain the main changes in concise language. Offer a next-month budget with editable category amounts and the assumptions behind them.
6. **Privacy and settings:** Explain what notification access exposes, let the user enable or disable it, choose whether to download or remove the local model, and provide an option to export or delete app data.

## Technical Approach

### Android application

- Build a native Android application in Kotlin with Jetpack Compose for the interface and Room for the local transaction database.
- Use a repository layer to keep the UI, import sources, categorization, analytics, and model runtime independent.
- Store records in app-private storage and use Android Keystore-backed encryption for sensitive local data. Do not transmit transaction details or model prompts to a server.
- Keep model inference on demand; release model resources when not in use to limit memory and battery use.

### Transaction collection

- **Paytm statements:** Support user-selected PDF and Excel statement files through Android’s document picker. Add CSV support where a compatible export is available. Parse locally and show a review screen before saving. Keep parsers tolerant of column and date-format variations; report rows that could not be read instead of silently dropping them.
- **Notifications:** Offer an optional Android `NotificationListenerService` for transaction notifications from user-selected payment or banking apps. Explain that notification access can expose notification content beyond transactions. Parse locally, limit processing to enabled source apps, and let the user disable access at any time. Notifications may be missing or incomplete, so do not treat them as a complete ledger.
- **Manual entry:** Allow adding, editing, and deleting transactions at any time.
- **Duplicates and corrections:** Prefer a provider transaction/reference ID for matching. When it is missing, use a conservative comparison of date/time, amount, direction, and counterparty; show possible matches for review. Preserve the original source and import details for traceability.

Paytm’s published customer instructions describe downloading statements in PDF or Excel from Balance & History and receiving them by email. Its developer documentation describes payment acceptance products; v1 therefore relies on statements and opt-in notifications rather than assuming a consumer transaction-history API exists.

### Normalized transaction record

Each saved transaction should contain:

- Local ID and optional source transaction/reference ID
- Transaction date/time and import date/time
- Amount in minor currency units and ISO currency code (INR by default)
- Direction: expense, income/refund, or transfer
- Counterparty/merchant text and optional payment source label
- Status: completed, pending, failed, or reversed/refunded
- Category, optional user note, source type, and source app/provider
- User review state and whether it counts toward spending/budget totals

Store amounts without floating-point arithmetic. Keep original imported text or source metadata only as needed to resolve parsing issues, and make its use visible and deletable.

### Categorization and analysis

- Categorize using transparent rules based on merchant text and user corrections. Let users edit categories and remember their corrections locally.
- Start with editable categories such as groceries, food, transport, bills, shopping, health, entertainment, travel, transfers, income, and uncategorized.
- Exclude failed transactions and internal transfers from expense totals by default. Treat refunds as adjustments to spending and show them distinctly. Allow users to correct these choices.
- Calculate totals, budget usage, trends, and month comparisons in deterministic application code. Define the budgeting month using the user’s local timezone and selected start day.
- Build model input from aggregated figures and user-provided planning preferences, not a raw dump of transaction history by default. Never let model output alter ledger records or financial calculations.

### Local language model

- Integrate Google LiteRT-LM through its Kotlin APIs as the first on-device inference runtime.
- Benchmark Gemma 4 E2B on the target 8 GB Android device. The current LiteRT-LM overview lists a 2.58 GB model and provides Android performance measurements for a flagship device; these figures are a starting point, not a guarantee for the target phone.
- Keep Gemma 3n’s smaller 2B active submodel as an alternative if the target phone cannot load or run Gemma 4 E2B smoothly. Select based on measured peak memory, response time, battery use, and summary quality.
- Download model weights only after clear user action and show storage requirements. Core tracking, reports, and budgeting must work when the model is absent, unavailable, or disabled.
- Constrain the model to explain computed summaries and suggest editable budget amounts. Validate structured outputs and fall back to a deterministic text summary if inference fails.

### Future banking connectivity

Investigate supported consent-based account data providers only after v1. Do not collect bank passwords, UPI PINs, OTPs, or other authentication secrets. Any future Account Aggregator integration needs a compliant provider relationship and explicit user consent; it is not a direct Paytm API shortcut.

## Privacy and Security Requirements

- No account credentials, UPI PINs, OTPs, or payment authorization data are requested or stored.
- Transaction imports, notification parsing, categorization, analytics, and model prompts run on-device.
- Notification access and model download are optional and separately explained.
- Provide clear controls to revoke notification access, remove the model, export user data, and delete all local records.
- Keep sensitive content out of logs, crash reports, and analytics. Do not add analytics or cloud backup of transactions in v1.
- Treat imported statements as sensitive files: read through the system document picker, process locally, and avoid retaining source files unless the user explicitly saves them.

## Delivery Phases

1. **Foundation:** App shell, local database, transaction record, manual entry/editing, categories, and dashboard totals.
2. **Imports:** Paytm PDF/Excel import, parser preview, duplicate review, refunds/status handling, and CSV support where available.
3. **Budgets and insights:** User budgets, monthly summaries, category trends, deterministic next-month budget calculations, and export/delete controls.
4. **Notifications:** Optional notification listener, source-app controls, parsing rules, and settings education.
5. **On-device model:** LiteRT-LM integration, model download/removal, Gemma device benchmark, structured summary generation, and low-memory fallback.
6. **Hardening:** Device testing, import edge cases, offline behavior, data protection review, accessibility, and battery/memory tuning.

## Acceptance Criteria

- The app can create, edit, categorize, search, and delete transactions without network access.
- A user can select a Paytm statement, inspect parsed rows and warnings, resolve duplicate candidates, and confirm the import.
- Unreadable rows are reported for review; failed transactions do not inflate expense totals; refunds and transfers are represented distinctly.
- Disabling notification access stops notification-based capture without affecting manual entry or statement imports.
- Monthly totals and budget remaining match deterministic calculations for the selected local budgeting period.
- A monthly summary and next-month suggestion can be generated offline with a downloaded model, and useful deterministic results remain available without it.
- The model is loaded only when needed; peak memory and response time are measured on the intended 8 GB phone, with the smaller model or graceful no-model mode available if needed.
- The user can export and delete local data, remove downloaded model files, and understand which optional permissions are enabled.

## Assumptions and Defaults

- The first release is for one user on Android, used in India; INR and the device’s local timezone are defaults.
- The first release is a tracker and planning tool, not a payment app.
- Statement import is the dependable source of history; notifications are an optional convenience and may not capture every transaction.
- All budgeting arithmetic is deterministic. The local model provides wording and suggestions, not authoritative financial advice.
- Direct bank or Account Aggregator connectivity is a later feasibility and compliance investigation, not a v1 dependency.

## Reference Links

- [Paytm: How to check UPI transaction history and download a statement](https://paytm.com/support/upi/how-to-check-upi-transaction-history-on-paytm)
- [Paytm developer documentation](https://www.paytmpayments.com/docs)
- [Google LiteRT-LM overview and Android model measurements](https://developers.google.com/edge/litert-lm/overview)
- [Google DeepMind Gemma 3n overview](https://deepmind.google/models/gemma/gemma-3n/)
- [RBI Account Aggregator directions](https://www.rbi.org.in/Scripts/NotificationUser.aspx?Id=10598)
