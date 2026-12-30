# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

This is the **Lightning Server / Kite UI Combo Library** - a Kotlin Multiplatform project that implements form generation, live querying, pre-built auth components, caching, and an automatically generated admin interface for Lightning Server applications.

## Project Structure

Three main modules:
- **client** - Multiplatform library (Android, iOS, JS, JVM) providing forms, auth components, and caching
- **admin** - JS-only admin panel application built on top of the client
- **server-client-utils** - JVM-only utilities for server-side SDK generation

## Build Commands

### Core Build Tasks
```bash
# Build all modules
./gradlew build

# Build specific modules
./gradlew :client:build
./gradlew :admin:build
./gradlew :server-client-utils:build

# Clean build
./gradlew clean build
```

### Testing
```bash
# Run all tests
./gradlew allTests

# Run platform-specific tests
./gradlew :client:jvmTest           # JVM tests only
./gradlew :client:jsTest            # JS tests (browser)
./gradlew :client:iosX64Test        # iOS simulator tests
./gradlew :client:iosSimulatorArm64Test

# Run specific test class
./gradlew :client:jvmTest --tests "*.SortToConditionTest"
./gradlew :client:jvmTest --tests "*.CacheReadableTest"
```

### Admin Panel (Web)
```bash
# Build production web bundle (admin)
./gradlew :admin:jsBrowserProductionVite

# Dev server on port 8010 (next free port if taken); proxies /api to localhost:8090
./gradlew :admin:jsViteDev
```

### Publishing
```bash
# Assemble source jars and documentation
./gradlew :client:androidReleaseSourcesJar
./gradlew :client:allMetadataJar
```

## Architecture

### Form Generation System (Renderer Places)

The core of the library is a pluggable **form rendering system** in `client/.../kiteui/forms/`, controlled by
`FormModule` (`defaults()` registers the built-ins). `FormModule.kt` holds the module's state and public API,
`FormModule.selection.kt` how a renderer is chosen (candidates, default, offered options, remembered choice, choice key),
`permissions.kt` visibility, permissions and validation, `Places.kt` the places, ids, renderer interfaces and
`RendererMatch`, and `RenderContext.kt` the context and `Enclosure`.

- **Places** (`Place`): where a value is drawn. `Line` (a cell, a chip), `Block` (a value in full), `Title`, `Card`,
  `Detail` (a record as a page), `Section` (a collection inside a page), `Page` (a collection filling a page). A place
  with nothing registered falls back (`Title`/`Card` → `Line`, `Detail` → `Block`, `Page` → `Section` → `Block`).
  Selection never throws: where only developer renderers apply the highest is drawn, and where nothing is registered
  at all the value is drawn as JSON with one warning.
- **Two interfaces**: a `ViewRenderer<T>` draws at one place (`view`, plus `empty` for an absent value and
  `exportTexts` for spreadsheets); an `EditRenderer<T>` edits (`edit`), wherever. Both are `Renderer<T>`: a stable `id`,
  a `name` and one-sentence `intent` for the switcher, `developer` (offered only when `offerDeveloperRenderers`; never
  the default unless nothing else applies), `drawsLabel` and `width` (arranges columns and rows, never picks). Nothing
  else on a renderer touches selection: when it applies and how strongly belong to its registration. A view for `T`
  draws a `T?` too (the module draws "Not set", or "—" in a line); an editor for `T?` is registered for `T?` itself.
- **Matches**: a registration's `RendererMatch` is one flat data class of conditions, every one given must hold (a null
  one isn't checked), plus its `priority` (default 1.0): `specificField` (one field of one model), `requireAnnotations`
  (instances, rebuilt from a server's schema too), `requireAnnotationNames` (by FQN, for one with no instance, such as
  `@References`), `requireKinds`, `requireSerialName`, `requireNullable` (editing only; viewing ignores it) and
  `requireOther` (a test of the context and module, checked last). `RendererMatch.type(X.serializer())` is one type by
  serial name, generic arguments ignored; it takes `requireNullable` from the serializer, so it edits only `X` and
  `type(X.serializer().nullable)` only `X?`. A match with no conditions takes anything. Say what a field can say in
  that field; `requireOther` is for the rest (the serializer's class, the module's types, whether a row of buttons
  fits). `within = Enclosure(place, rendererId)` on `register` limits a registration to drawings inside that enclosure.
- **Priority** picks among the registrations whose match holds: the highest that isn't a developer renderer is the
  default, and the others are offered by descending priority. The library's registrations use 0 to 2, so an app
  replaces one with a priority above 2; something to offer but not choose by default takes a low one (under 0.5). A
  renderer may be registered at several priorities, one registration per situation (horizontal chips: any list at
  0.5, a list of sort parts at 1.2). Two different renderers tied at the top draw the first registered, with one
  warning per place and type; registration order decides nothing else, and the library has no ties of its own
  (`PlacesSelectionTest`). the warning for a tie lists every registration considered (`FormModule.explain`, internal), with its priority, its
  match's conditions and what became of it.
- **Registering**: `register(match, place, viewRenderer)` and `register(match, editRenderer)`. A new type usually needs
  a view at `Line` (which every other place falls back to) and an editor. From `SpecialTypeRenderers.kt`:
  ```kotlin
  register(RendererMatch.type(Cents.serializer()), Place.Line, DollarsViewRenderer)   // DollarsViewRenderer: ViewRenderer<Cents>
  register(RendererMatch.type(Cents.serializer()), DollarsInputEditRenderer)
  ```
- **Overriding one place or one field**: register only there. The admin draws every record's page without its `_id`
  by registering at `Detail` alone (`credentials.kt`, `RecordPage` in `DetailAdminScreen.kt`):
  `register(RendererMatch(requireKinds = setOf(StructureKind.CLASS)), Place.Detail, RecordPage)` (the library has
  nothing at `Detail`, so the default priority does). Where the library has a renderer, the override says it replaces
  it with a priority above 2; one field of one model, from `PlacesInRenderersTest`:
  `register(RendererMatch(specificField = FieldsTestRacer.club, priority = 3.0), Place.Line, Shouted)`. Any renderer,
  the library's included, can be registered this way:
  `register(RendererMatch(specificField = PlacesTask.summary, priority = 3.0), Place.Title, MultilineTextRenderer)`.
- **Drawing**: `module.view(context, value)()` and `module.form(context, validated)()` draw with the renderer chosen
  for `context.place`; `RenderContext` carries the serializer, the field's annotations, `location` (the record and path
  being edited), `place`, `enclosing`, `route`, and the `label` a `drawsLabel` renderer draws itself. The module appends
  `Enclosure(place whose registration was used, renderer.id)` to the context it hands a renderer, so a renderer drawing
  a part builds the part's context with the internal `context.child(serializer, place, location, annotations)`, which
  keeps that chain; `within` and `specificField` overrides then reach the part.
- **Options and choices**: `options(context)` / `editOptions(context)` list the default, the other renderers that
  apply by descending priority, then developer ones when `offerDeveloperRenderers` is on (so an
  app's override never hides the library's renderer). A choice is kept in `remembered` (a `MutableReactive<Map<ChoiceKey, RendererId>>`
  the app persists, keyed by place and model and field, or route for a collection), and ignored once no longer
  offered. `rendererMenu(context, options)` is the switcher: a small three-dot menu for the end of a label's line, each option by
  name and intent. It shows for a collection, card or record's page (`Detail`) with two or more options, and for a
  single value only with `offerDeveloperRenderers`; labelled fields and table column headers carry it themselves.
  `chosen(context)` and `chosenEditor(context)` say reactively which view or editor is chosen, for a page that draws
  one option itself (the admin's linked table) or redraws on a change (its record page).
- **Fields** (`fields.kt`): `fieldForm`/`fieldView(on, path, label)` render one field of a record (editing a `MutableValidated`, read-only a `Reactive`), `fieldsForm`/`fieldsView(on, vararg paths)` several with `@Group` members sharing a row, as do fields side by side whose names start with the same camel-case word (`mailingStreet`, `mailingCity`; not `is`/`has`; an explicit `@Group` wins); otherwise a record's own fields take a line each, and never two unrelated ones on one line. A record inside a record (the `Fields` renderer with a location) flows its fields along wrapping lines, as they belong together; a field with no `FormField.width` (text of no known length, a section, a checkbox) takes a line of its own. Editors are drawn at their editor's `width` (a view's `width` is only for a table column): text holds its whole `@MaxLength` up to 60 characters (`inputWidthFor`), longer or unlimited text takes the form's width, dates, times, IDs, money and numbers have fixed widths that hold their widest value, and an enum's dropdown its longest label (an enum of at most five values named in at most 12 characters is a row of buttons instead, `SegmentedEditRenderer`, with the dropdown offered); read-only fields at the top level are not sized. Editing, the minority of the fields the annotations leave editable is marked after its label (`markingRequired`): a field is required when it is not null, has no default and is not a Boolean or a collection; when most are required the others say "(optional)", otherwise the required ones get " *". Each record (and each record inside one) is judged on its own fields; issues name a field without its mark. They are context functions on `FormModule` (`with(module) { ... }`). Pass a `MutableValidated<T>` (`Draft(ref).validated()`) to the `…Form` ones, a `Reactive<T>` to the `…View` ones. Paths may be nested (`Model.address.notNull.city`).
- **Visibility**: `FormModule.visibility(record, path)` says whether a field is hidden, read-only or editable: `visibilitySettings` over the annotations on every field the path passes through and, for a record held in a `Draft`, the type's permissions (`TypeInfo.permissions`); a saved record's `_id` is read-only unless `savedIdsEditable`. Fields are read-only while permissions load and when they can't be loaded (never more permissive than loading); `fields` then says so once. Each type's permissions are requested once per module and shared with its `copy()`s. Rules are judged on the record as the server sent it, already masked. `defaultFields(serializer)` is the fields annotations don't hide, ordered by `fieldOrder` (importance or declaration).
- **Validation**: each edited field reports issues on its own `MutableValidated` node: `FormModule.validators` (annotation rules), the permissions' `limitedTo`, and text an editor can't read. They show under the field once KiteUI's `context.submitAttempted` is `true`. A screen sets `context.submitAttempted = Signal(false)` at its top; on Save it sets it to `true` and sends nothing while `record.issues()` isn't empty. A plain `MutableReactive` shows no issues. Each field names its issue by its label, a nested field under its record's ("Address, City: …") and a list item's by its place ("Members, Item 2, Name: …"); `ElementContext.elementShowing(issue)` finds the field showing an issue, to bring into view; the admin's `notSavedSummary(record)` uses it to list them under "Not saved." `FormModule.validators` word a length as "36 of 30 characters: 6 too many" and a range as "Must be from 15 to 600".
- **Records** (`DataClassRenderer.kt`): a data class is its title fields at `Line` and its `defaultFields` ("Fields") at `Block` and as its editor, so `form(module, serializer, value)` gives the whole generated form. A list of records is a table at `Block` and `Section`, with the list offered beside it; the list draws each item at `Card`, where a stored record (one with a `TypeInfo`) is `RecordCardViewRenderer`: its title, status chips and its table's other default columns, linking to its page. Which library renderer wins is decided by the priorities on its registrations.
- **Types**: `FormModule.types = listOf(TypeInfo(...), ...)` is the one registry of model types; `module.typeInfo(serialName)` looks one up. Foreign keys, permissions and reverse relations all read it.
- **Tables**: `renderTable` and `ColumnInfo.tableColumn` sit on KiteUI's `@ExperimentalKiteUi` `tableWindowed`, so they are experimental too; opt in with `@OptIn(ExperimentalKiteUi::class)` on the function that uses them.
- **Reverse relations** (`ReverseRelation.kt`): `module.reverseRelations(typeName)` finds every field, on the types in `FormModule.types`, that references `typeName` (field or typed-ID `@References`, nullable, or list/set elements), named by `@Reverse`, else the plural model name, prefixed by the field's name when several of the model's fields reference the type; `relation.condition(id)` matches the records pointing at `id`. Set `types` alongside `typeInfo`.
- **Status chips** (`StatusChips.kt`): `statusChips(on, serializer)` shows a chip per `@Status` field with something to say (an enum's value; Upcoming / Active / Past for a date range; the field's name for a true Boolean or a set nullable, without a trailing "At" for a timestamp); table cells of `@Status` columns show the same chip.
- **Absent values**: a nullable data class edits as "Add …" / a section with "Remove" (`OptionalSectionRenderer`; `NullableRenderer`'s checkbox is offered beside it at a lower priority). Add/Remove assign the whole value, which every rule below the field applies to, so they are offered only when `ModelPermissions.mayAssign` (beside `fieldVisibility`, built on `allowed(Modification)`) says the server would accept it; the fields inside keep their own rules. A value that is null or blank text reads as absent (`isAbsent` in `FormModule.kt`): `FormModule.view` draws "—" in a line and "Not set" elsewhere, in a cell and under a label alike, so renderers needn't handle it. An empty collection isn't absent; it says it is empty.
- **Export** (`ViewRenderer.exportTexts`, taken from the renderer chosen at `Line`; `FormModule.exportCsv(items, columns)` in `TableRenderer.kt`): each renderer says how a whole column of values reads in a spreadsheet (titles for references, display names, ISO dates), in one call per column so a reference column costs one query (`ForeignKeyRenderer` fetches all its IDs through `cache().uncached`, 500 per request, and titles them with `titleOf`). `exportCsv` uses each column's chosen renderer, never passes it a value the row's permissions hide (that cell is empty), and prefixes `'` to a non-number cell starting with `= + - @`, tab or CR (formula injection). A new renderer whose `toString()` isn't what a person would type should override `exportTexts`; one wrapping another renderer must hand it the whole column in one call, never one call per value.
- **Editors that can't always build a value** (dates, IDs, `OngoingLocalDateRange` with its end before its start) edit a buffer through `lensWithBuffer` and report an issue rather than writing or throwing.

### ModelCache - Live Data Management

`ModelCache` provides intelligent client-side caching with real-time synchronization:

- **Multi-layer**: Combines local cache, batched requests, and optional WebSocket updates
- **Smart Polling**: Automatically fetches based on `maximumAge` and `pullFrequency` parameters
- **WebSocket Integration**: When available, uses `SharedCollectionUpdatesSocket` for real-time updates to reduce polling
- **Reactive Tracking**:
  - `detail(id)` - Single item tracking by ID (`Reactive<T?>`)
  - `query(query)` - Collection tracking with pagination (`LimitReactiveList<T>`)
  - `ref(id)` - `ModelStore.Reference`: the cache plus an ID, readable/writable like a file handle, with `draftOrThrow()`, `draftOrNull()` and `draftOrElse { }` for edit forms
- **One store**: `CoverageIndex` holds every item once, plus timestamped *claims* about which queries
  it knows completely. A read is answered locally only when a claim backs it; otherwise it fetches.
  Looking an item up by ID is not a special case - it is a query for one row, so a list that already
  covered the item answers it without a request.
- **Where claims come from**: mostly one inference - a query returning fewer rows than its limit has
  run off the end of its results, so it knows that condition completely. A query that fills its limit
  knows only as far as its last row, and pagination extends that boundary with a cursor.
- **Trap**: reading a `query(...)` once (`mc.query(q)()`) answers at once with what is held, which can be only
  the rows a table has paged in so far. To read every matching row (an export), use `mc.uncached.query(q)`.

### Authentication System

Modular **proof-based authentication** supporting multiple methods:

- **Proof Components**: Email, SMS, Password, TOTP, Backup Codes, WebAuthN/Passkeys
- **AuthComponent**: Main login flow with progressive proof gathering
- **ReAuthComponent**: Re-authentication for elevated permissions
- **Known Device**: Optional persistent device recognition
- **Session Management**: Configurable session lengths with refresh tokens

Related files: `client/src/commonMain/kotlin/com/lightningkite/kiteui/auth/`

### Admin Panel Architecture

Schema-driven auto-generated admin interface:

- **Schema-Driven**: Fetches `LightningServerKSchema` from server at runtime
- **ExternalLightningServer**: Bridges server schema to client-side `ModelCache` instances
- **Collection Screens**: Auto-generated CRUD with filtering, sorting, bulk import/export (CSV), customizable columns
- **Permissions-Aware**: Respects `ModelPermissions` from server: `loadedPermissions` (credentials.kt) loads each collection's once per sign-in, as a `Result`; screens read it through `permissionsOf` (nothing allowed while loading or when it failed) and the form module's `TypeInfo.permissions` awaits the same map, so Edit/Delete/Add and the fields always agree
- **Record page** (`DetailAdminScreen.kt`): opens read-only with a header (link back to the list unless beside it, model, ID with copy, title, status chips, Edit, and an Actions menu with "Show as" (its page or form as JSON, with Developer Views on) that ends in Delete); Edit (or `?edit=true`) shows the form with Cancel and Save. The page is `CanBlockBack`, asking before leaving unsaved changes; its draft is made per render because browser back re-renders the same page object.
- **Related records and actions**: a record's page shows `reverseRelations` below the form (inline table up to `AdminSettings.inlineRelatedUpTo`, else a counted link; the empty ones share one "None yet" line; its columns can be changed and are kept in `AdminSettings.relatedColumns`, and a link opens the same list and columns on its own page) with "Add" in a dialog, and offers as actions the endpoints that take the model's typed ID as a route parameter or body (`detectItemActions`; untyped IDs fall back to name/path scoring)
- **Side by side**: on windows from 100rem (and `AdminSettings.sideBySide`), `CollectionAdminPage` renders the selected row's `DetailAdminPage` (`?selected=` in the URL, `closePane` set) or a `NewItemAdminPage` (`?new=true`, `leavePane` set) itself beside the list, which has the full width while neither is open; the list page is `CanBlockBack` through the shown page's guard. One guard (`guardSidePane`) watches both parameters however they change (row, Add, Close, URL, back/forward) and asks before discarding the pane's unsaved changes, putting them back if declined; `new` wins over `selected`, so cancelling returns to the selected record. While the pane is editing or creating, the list stays side by side when the window narrows.
- **Signed-in user**: `adminFormModule` sets `FormModule.signedIn` to a `Reactive` of the subject's `getSelf()`, read when known (never awaited before a page renders), which offers "<Field> is me" filters (`isMeFilters`) and words matching chips "is me".
- **Saved views** (`SavedViews.kt`): a list's query parameters (the same strings `CollectionAdminPage` keeps in its URL) under a name, in local storage per server URL; pinned ones are cards on Home. `SavedView.problem(serializer)` decodes them against the current schema, so a stale view shows disabled instead of silently falling back to the page's defaults.
- **Statistics** (`CollectionStatsPage.kt`): only fields your read mask never masks are offered to group or aggregate by (`countsAllRowsOf`: the server leaves masked rows out of such totals); groups are labelled with one `exportTexts` call; a group opens the list through `drillDownCondition`, which writes the shape the simple filter (`SimpleFilter`) reads back.
- **Real-time**: Built on `ModelCache` for live data updates

Related files: `admin/src/commonMain/kotlin/com/lightningkite/lightningserver/admin/`

### Lightning Server Integration

- **Typed Endpoints**: Client interfaces mirror server REST endpoints via code generation
- **ClientModelRestEndpoints**: Standard REST operations (query, insert, modify, delete, bulk)
- **ClientModelRestUpdatesWebsocket**: Optional WebSocket for live updates
- **SDK Generation**: Server can generate typed client SDKs with caching wrappers (`CachingSdk`)

### Kite UI Integration

- **ViewWriter DSL**: Declarative UI using Kite UI's view writer pattern
- **Reactive Bindings**: Deep integration with `Signal`, `Readable`, `Mutable`, `MutableReactive`
- **Navigation**: Page-based routing with query parameters
- **Platform Abstractions**: File upload, clipboard, downloads via `ExternalServices`

## Important Conventions

1. **Serialization-Driven**: Heavy use of `kotlinx.serialization` - most data models must be `@Serializable`
2. **Annotation Metadata**: UI behavior driven by annotations like:
   - `@AdminHidden` - Hide field in admin
   - `@Multiline` - Render text as textarea
   - `@MaxLength(n)` - Enforce max length
   - `@References(OtherModel::class)` - Foreign key rendering
3. **Reactive Context**: Most UI operations happen within `ReactiveContext` for automatic dependency tracking
4. **Resource Management**: `ResourceUse` pattern for cleanup when UI components unmount
5. **Lens Pattern**: Bidirectional transformations via `MutableReactive.lens` for mapping between data models and UI state
6. **Signal-based State**: Mutable state wrapped in `Signal<T>` for reactive updates

## Key Files

- `client/src/commonMain/kotlin/com/lightningkite/kiteui/forms/FormModule.kt` - Form registry (selection in `FormModule.selection.kt`)
- `client/src/commonMain/kotlin/com/lightningkite/lightningserver/db/ModelCache.kt` - Caching system
- `client/src/commonMain/kotlin/com/lightningkite/lightningserver/db/CoverageIndex.kt` - What the cache knows
- `client/src/commonMain/kotlin/com/lightningkite/kiteui/auth/` - Auth components
- `admin/src/commonMain/kotlin/com/lightningkite/lightningserver/admin/CollectionAdminScreen.kt` - Main admin CRUD screen

## Development Notes

- Use `./local/` directory for temporary files (not `/tmp`)
- Project uses custom Maven repo at `https://lightningkite-maven.s3.us-west-2.amazonaws.com`
- KSP (Kotlin Symbol Processing) generates field metadata in `build/generated/ksp/`
- iOS example project located at `example-app-ios/KiteUI Example App`
