# Changelog

## Unreleased

### Forms

- **Added `field(on, path, label)` and `fields(on, paths)`**, context functions on `FormModule` for arranging a form by hand: `with(module) { field(racer, Racer.name); fields(racer, defaultFields(Racer.serializer()) - setOf(Racer.name)) }`. Passing a `MutableValidated<T>` renders editors, a `Reactive<T>` views; a field that annotations hide renders nothing. Paths may be nested (`Racer.address.notNull.city`).
- **Added `FormModule.defaultFields(serializer)`** (the fields annotations don't hide) and **`FormModule.fieldOrder`** (`FieldOrder.Importance`, the default, or `FieldOrder.Declared`).
- **Added `FormModule.visibility(record, path)`**, a `Reactive<FieldVisibility>` for one field of a record: the most restrictive of `visibilitySettings` over every field the path passes through.
- **Removed `FormModule.effectiveVisibility(context)` and `Field.fieldVisibility(module)`** (breaking); use `FormModule.visibility(record, path)`. **Removed the unused `Field.visibility(module)`** (breaking).
- **`RenderContext` gained `location`** (a `FieldLocation`: the record being edited and the path to this value), null for a standalone value.
- **`DataClassRenderer` is now built on the same field rendering**; generated forms look as before.
- **Fixed `ForeignKeyRenderer.view` and `cellView` crashing** on a reference declared only on a typed ID class.
- Admin: new setting "Fields in Declared Order".
- **Fields now follow the server's permissions.** `TypeInfo` gained `permissions: suspend () -> ModelPermissions<T>`, defaulting to `cache().uncached.permissions()`. For a record held in a `Draft`, `FormModule.visibility` hides fields the read mask hides and makes fields read-only that the record's `update` or `updateRestrictions` won't let you change (read-only while permissions load; annotation rules only if they fail to load). Any other record is treated as new and stays editable. The rule itself is **`ModelPermissions.fieldVisibility(saved, path)`**.
- **Nullable, value-class and sealed renderers pass `location` on**, so fields nested inside them follow permissions too.
- **A bare `Uuid` field is no longer hidden by default** (breaking); a field with no annotation rule is editable. Annotate it `@AdminHidden` to hide it.
- Admin: Save, Delete and Add New are shown only when the permissions allow updating, deleting or creating.
- **Added `SimpleConditionRenderer`**, now the default editor for a `Condition<T>` on a data class (`ConditionRenderer`, "Fill In The Blank", remains the alternative and the editor for other types). It shows the condition as a list of filters, one row each: a field (nested ones included, indexed fields offered first), an operator for the field's type (text: contains / is; enums, booleans, IDs: is / is one of; numbers and dates: at least / at most / is; lists: contains; nullable fields also is set / is not set) and a value edited with the field's normal renderer. Parts it can't express (an `Or`, `Not`, regex, …) show read-only with a remove button and are otherwise never changed. Registered by `registerCondition()`.
- **Added `conditionChips(condition)`**: each part of a condition as a removable chip, worded with `friendly()`.
- Admin: the filter menu has its own Simple / Advanced switch, remembered for the session, and the summary under the toolbar shows the filter as chips.

### Networking

- **`ConnectivityFetcher` and `BulkFetcher` take `metadata: suspend RequestMetadata.() -> Unit`** in place of `calculator`, and implement `Fetcher.withMetadata`. Creating them with `calculator` is deprecated.
- **WebSocket metadata is now URL-encoded** when appended to the socket URL as query parameters.
- **`AuthClientEndpoints.accessToken(sessionToken, forceInvalidate, maxAge)` now returns an `AccessToken`** (`suspend () -> String`), the bare token, instead of a header-list lambda (breaking). `maxAge` (default 4 minutes) is how long a fetched token is reused. Send it with `api.withMetadata { set("Authorization", accessToken()) }`.
- **`LightningServerAuthentication.accessToken` is now an `AccessToken`**, not a header-list lambda.
- **Added `AuthClientEndpoints.accessTokenFromCookie(forceInvalidate, maxAge)`**, which gets access tokens from the HttpOnly refresh-token cookie (`getTokenFromCookie`) with the same reuse rules as `accessToken`. After logging in, hand the refresh token to `setRefreshTokenCookie` instead of storing it. Call it on endpoints built over `ConnectivityFetcher(webIncludeCredentials = true)`, not `BulkFetcher`; a 401 on first use means logged out.
- **`ConnectivityFetcher` gained `webIncludeCredentials`** (send and accept cookies on cross-origin browser requests; the server's CORS must allow credentials), carried through `withMetadata`.
- Requires lightning-server with the cookie session endpoints (`subsession` and `SubSessionRequest` are gone) and KiteUI with `webIncludeCredentials` on `fetch`.

### Files

- **`FileReference.toServerFile` takes `ClientFileUploadEndpoints`** (what generated SDKs now emit) and follows its flow: `getFileUploadUrl()`, PUT the file, `verifyUpload(token)`. It now returns a non-null `ServerFile` and throws if the PUT is not successful. `ClientUploadEarlyEndpoints` is a deprecated typealias of the new interface in lightning-server, so existing callers still compile.

### Auth Components

- **Added stable `debugName` values to all interactive auth elements**, making it possible for AI driver tests and automated test suites to reliably target every interactive element without fragile index-based paths.

  **`AuthComponent` / `authComponent()`**
  - `"primaryInput"` — email/phone/username text input
  - `"cancelButton"` — back/cancel button shown while proofs are in progress
  - `"usePasskeyButton"` — passkey/WebAuthN trigger button
  - `"rememberDeviceCheckbox"` — "This is my device" checkbox
  - `"keepLoggedInCheckbox"` — extended session duration checkbox
  - `"loginButton"` — final login button in the finalization screen
  - Proof picker buttons use the proof method name as `debugName` (e.g., `"Email Code"`, `"Text Code"`, `"Enter Password"`, `"Use Authenticator App"`, `"Enter Backup Code"`)

  **`ReAuthComponent` / `reAuthComponent()`**
  - `"loginButton"` — final login button
  - Proof picker buttons use the proof method name as `debugName` (same as above)

  **`EmailProofComponent`**
  - `"codeInput"` — email verification code text input
  - `"submitButton"` — submit code button
  - `"resendButton"` — resend code button

  **`SmsProofComponent`**
  - `"codeInput"` — SMS verification code text input
  - `"submitButton"` — submit code button
  - `"resendButton"` — resend code button

  **`PasswordProofComponent`**
  - `"passwordInput"` — password text input
  - `"submitButton"` — submit button

  **`TotpProofComponent`**
  - `"codeInput"` — TOTP code text input
  - `"submitButton"` — submit button

  **`BackupCodeProofComponent`**
  - `"codeInput"` — backup code text input
  - `"submitButton"` — submit button
