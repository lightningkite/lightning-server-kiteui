# Changelog

## Unreleased

### Forms: renames from the release review (breaking)

- `field`/`fields` → `fieldForm` and `fieldsForm` (a `MutableValidated`, editing) and `fieldView` and `fieldsView` (a `Reactive`, read-only). The `fields` ones take `vararg paths` instead of a `List`; pass a list with `*paths.toTypedArray()`. `fieldsView` takes `enclosing` by name after the paths.
- `Condition.parts()` and `List<Condition>.joined()` are now `andParts()` and `joinedWithAnd()` (the admin uses them, so they stay public).
- Every renderer is named for what it is: `…ViewRenderer`, `…EditRenderer`, or `…Renderer` when it is both (`Table` is now `TableViewRenderer`, `Upload` `UploadEditRenderer`, `Fields` `FieldsRenderer`). `RendererId`s, which are stored in saved choices, are unchanged.
- `pickByMagnitude(value, units)` is now `List<ValueUnit<T>>.pickByMagnitude(value)`, and internal: only the numeric unit renderers use it.
- `FormModule.explain` is internal; the tie warning still prints it.
- `exportCsv(module, items, columns)` is now `FormModule.exportCsv(items, columns)`.
- `Condition.friendly()` is now `toHumanReadableString()`.
- `ColumnInfo` and `exportCsv` are `@ExperimentalKiteUi`, like `renderTable` and `tableColumn`: their shape depends on an open design question about collection renderers. Opt in with `@OptIn(ExperimentalKiteUi::class)`.
- `notSavedSummary` is gone from the library; it is presentation, and now lives in the admin. The library exposes `ElementContext.elementShowing(issue)`, the field currently showing an issue, for bringing it into view.

### Forms: renderer places (breaking)

A renderer now says where it draws. See "Form Generation System" in `.claude/CLAUDE.md`.

Removed, with what replaces each:

- `Renderer` with `view`/`form`/`cellView`/`cellForm`/`labeledForm`/`labeledView`/`columnWidth`/`priority` →
  `ViewRenderer<T>` (`view` at one `Place`, `empty`, `exportTexts`) and `EditRenderer<T>` (`edit`), both `Renderer<T>`
  (`id`, `name`, `intent`, `developer`, `drawsLabel`, `width`). A renderer no longer says when it applies or how
  strongly; its registration does. `alternative` is gone: register such a renderer at a low priority (under 0.5).
- `Selector` and `Renderer.priority` → `RendererMatch<T>`, one data class whose conditions (`specificField`,
  `requireAnnotations`, `requireAnnotationNames`, `requireKinds`, `requireSerialName`, `requireNullable`,
  `requireOther`) must all hold, with the registration's `priority: Double` (default 1.0);
  `RendererMatch.type(serializer)` matches one type by serial name and, when editing, its nullability. The highest
  priority among the registrations that apply is the default; the library's use 0 to 2, so an app replaces one with
  a priority above 2. A tie between two renderers at the top draws the first registered and warns once;
  registration order decides nothing else. `FormModule.explain(context)` lists every registration considered for a
  context, with its priority and conditions, and what became of it.
- `register(selector, renderer)` → `register(match, place, viewRenderer, within?)` and `register(match, editRenderer, within?)`.
- `FormModule.select`, `selectAll`, `selectionKey`, `rendererSelections`, `enableRendererSwitching` → `options`,
  `editOptions`, `remembered` (choices by `ChoiceKey`, persisted by the app) and `offerDeveloperRenderers`.
- `labeledFormWithSwitcher`/`labeledViewWithSwitcher`, `subrendererSelector` and the `labeledForm`/`labeledView`/
  `cellForm`/`cellView` helpers → `fieldForm`/`fieldView`, `fieldsForm`/`fieldsView` and the new `rendererMenu(context, options)`.
- Cell views → views registered at `Place.Line`; in-cell editing is gone.
- `extraWidth`/`columnWidth` → `Renderer.width(context, module)`.
- `Renderer.exportTexts` → `ViewRenderer.exportTexts`, taken from the renderer chosen at `Line`;
  `FormModule.exportTexts(context, values)` is public.
- `ColumnInfo(path, module)`, `ColumnInfo(path, renderer)`, `renderer()` and `columnWidth()` →
  `ColumnInfo(path, rendererSelected: RendererId?)`; a saved view's old renderer name is ignored.
- The nullable view renderers → `ViewRenderer.empty`; a view for `T` draws a `T?`.
- `DataClassRenderer`/`TableRenderer` as special cases → registrations for `RendererMatch(requireKinds = setOf(CLASS))`
  and `RendererMatch(requireKinds = setOf(LIST))`.

Added: `Place`, `RendererId`, `ChoiceKey` (both serializable), `Enclosure`, `RenderContext.place`/`enclosing`/`route`/
`label`/`description`, `FormModule.chosen(context)`, `rendererChoices(context, options)` (what that menu opens, for
putting in another menu) and `rendererMenu(context, options)`: a small menu naming the current
choice, shown for a collection or card with two or more options, and for a single value only with
`offerDeveloperRenderers`; labelled fields and table column headers carry it. Sections offer the list of cards beside
the table, and CSV to developers.

Admin: "Show View Type Switcher" is now "Developer Views" (`AdminSettings.developerRenderers`); choices persist in
`AdminSettings.rendererChoices`. The list page offers its collection's options in its ⋮ menu, under "Show as", a record's heading is its
`Title` view and its reading its `Detail` view, and each related-records section offers its options.

### Forms

- **Added `fieldForm`/`fieldView(on, path, label)` and `fieldsForm`/`fieldsView(on, vararg paths)`**, context functions on `FormModule` for arranging a form by hand: `with(module) { fieldForm(racer, Racer.name); fieldsForm(racer, *(defaultFields(Racer.serializer()) - setOf(Racer.name)).toTypedArray()) }`. Passing a `MutableValidated<T>` renders editors, a `Reactive<T>` views; a field that annotations hide renders nothing. Paths may be nested (`Racer.address.notNull.city`).
- **Added `FormModule.defaultFields(serializer)`** (the fields annotations don't hide) and **`FormModule.fieldOrder`** (`FieldOrder.Importance`, the default, or `FieldOrder.Declared`).
- **Added `FormModule.visibility(record, path)`**, a `Reactive<FieldVisibility>` for one field of a record: the most restrictive of `visibilitySettings` over every field the path passes through.
- **Removed `FormModule.effectiveVisibility(context)` and `Field.fieldVisibility(module)`** (breaking); use `FormModule.visibility(record, path)`. **Removed the unused `Field.visibility(module)`** (breaking).
- **`RenderContext` gained `location`** (a `FieldLocation`: the record being edited and the path to this value), null for a standalone value.
- **`DataClassRenderer` is now built on the same field rendering**; generated forms look as before.
- **Fixed `ForeignKeyRenderer.view` and `cellView` crashing** on a reference declared only on a typed ID class.
- Admin: new setting "Fields in Declared Order".
- **Fields now follow the server's permissions.** `TypeInfo` gained `permissions: suspend () -> ModelPermissions<T>`, defaulting to `cache().uncached.permissions()`. For a record held in a `Draft`, `FormModule.visibility` hides fields the read mask hides and makes fields read-only that the record's `update` or `updateRestrictions` won't let you change (read-only while permissions load, and when they can't be loaded, which `fields` then says in one quiet line above the fields; each type's permissions are requested once per module, and a `copy()` shares them until it is given its own `typeInfo`). Any other record is treated as new and stays editable. The rule itself is **`ModelPermissions.fieldVisibility(saved, path)`**.
- **Nullable, value-class and sealed renderers pass `location` on**, so fields nested inside them follow permissions too.
- **A bare `Uuid` field is no longer hidden by default** (breaking); a field with no annotation rule is editable. Annotate it `@AdminHidden` to hide it.
- Admin: Save, Delete and Add New are shown only when the permissions allow updating, deleting or creating.
- **Added `SimpleConditionRenderer`**, now the default editor for a `Condition<T>` on a data class (`ConditionRenderer`, "Fill In The Blank", remains the alternative and the editor for other types). It shows the condition as a list of filters, one row each: a field (nested ones included, indexed fields offered first), an operator for the field's type (text: contains / is; enums, booleans, IDs: is / is one of; numbers and dates: at least / at most / is; lists: contains; nullable fields also is set / is not set) and a value edited with the field's normal renderer. Parts it can't express (an `Or`, `Not`, regex, …) show read-only with a remove button and are otherwise never changed. Registered by `registerCondition()`.
- **Added `conditionChips(condition)`**: each part of a condition as a removable chip, worded with `friendly()`.
- Admin: the filter menu has its own Simple / Advanced switch, remembered for the session, and the summary under the toolbar shows the filter as chips.
- **`renderTable` is now built on KiteUI's `tableWindowed`, which renders only the rows near the screen.** `renderTable` and `ColumnInfo.tableColumn` are `@ExperimentalKiteUi`, as KiteUI's table is: callers opt in. It keeps reordering by dragging headers, removing and adding columns, renderer switching, paging a `LimitReactiveList` as you scroll, the empty state and row links/actions. Each column is as wide as its renderer's `columnWidth`, so a wide table scrolls sideways. Narrower than 40rem the rows stack as label/value pairs, and the column controls, which live in the header, are not shown.
- **`renderTable` is now an extension on `ElementWriter.CanAddTheme`** (was `CanAddScrolling`; breaking): the table applies its own theme and scrolling, so it can't follow a scrolling modifier.
- **Added `renderTable(extraColumns = ...)`**: computed `TableColumn`s shown after the data columns.
- **Added `ColumnInfo.tableColumn(module)`**: a column as a KiteUI `TableColumn`, rendered with the renderer's `cellView`.
- **Adding a simple filter never throws**: on a field whose type has no default value it logs a warning and adds no row.
- **"Is one of" on a reference field picks references.** Set, List and horizontal-list editors pass the field's `@References`/`@MultipleReferences` on to their elements (other field annotations, like `@MaxSize`, still describe the collection), and `ForeignKeyRenderer` no longer claims a collection itself, so a `@MultipleReferences` list is now a list of reference pickers.
- **`conditionChips` wraps** onto more lines instead of overflowing; so does the admin's summary line.
- Demo: a `StaffMember` model whose salary is masked from non-admins, whose badge can never change, and which non-admins may edit only for themselves.
- **Fields report validation issues.** Each field `field`/`fields` edits reports on its own `MutableValidated` node what the new **`FormModule.validators`** (`AnnotationValidators`, checking `@MaxLength`, `@MaxSize`, `@IntegerRange`, `@FloatRange` and `@ExpectedPattern`) find wrong with it, and, for a saved record, why its permissions' `updateRestrictions` `limitedTo` would refuse the new value ("Must be: salary >= 0"). Each issue's `description` starts with the field's label. Issues are reported only while the editor is shown, and are recalculated as you type without rebuilding the editor.
- **`Renderer.labeledForm`'s default shows the value's issues** when it is a `MutableValidated`, using KiteUI's `field(label, validate)`: under the input once the form's `context.submitAttempted` is `true`. The other labeled editors (nullable, reference, value-class) show them the same way. A plain `MutableReactive`, as the `form(module, serializer, value)` helpers take, shows no issues unless you make it validated.
- **Number, date, time, ID, email and phone editors report text they can't read** ("Enter a whole number", "Enter a date", "Not a valid ID", …) instead of silently keeping the last value. `lensWithBuffer`'s issue now leaves the form along with the editor that made it.
- **A saved record's `_id` is read-only** (breaking for forms that edited it); set the new **`FormModule.savedIdsEditable`** to allow it. A new record's ID stays editable.
- **A read-only field shows its value as plain text** under its label, not inside an input's border.
- **Number views are formatted as their inputs are** (`64,000`), in tables and read-only fields alike.
- **Table cells are empty where the row's permissions mask the field**, rather than showing the server's placeholder.
- **`conditionChips` takes no room when there are no chips.**
- Admin: Save, Create, and an item action's Run stay enabled; clicking them with issues shows each field's issue under it and a list above the buttons, and sends nothing. The ID of an existing record is read-only unless "Edit Unrecommended Fields" is on, which keeps "Re-create and Delete" reachable. The detail page's buttons wrap on narrow screens.
- Demo: `StaffMember.name` has a `@MaxLength(30)` and a salary must be at least zero.
- **Added `FormModule.reverseRelations(typeName)`**: every field, on any type in the new **`FormModule.types`**, that references `typeName`, as a **`ReverseRelation`** (`name`, `type`, `field`, and `condition(id)` matching the records whose field points at `id`). A field references a type through `@References`/`@MultipleReferences` on the field or on its type (a typed ID class), on its own, nullable, or as the elements of a list or set. A model's own `_id` is not a relation. The name is the field's `@Reverse` name, else the deprecated `@References(reverseName = …)`, else the plural model name when the field is the model's only one referencing that type or is named after it (`Racer.club` → "Racers"), else "Field – Models" ("Former Team – Players"; the admin's old special case that called any `owner` field just "Documents" is gone). A reference to a type the module doesn't know is skipped with a console warning. `copy()` carries `types`.
- **`FormModule.types` is now a `List<TypeInfo<*, *>>` and the only registry of types; `FormModule.typeInfo` is a function looking a type up in it by serial name and is no longer assignable** (breaking). Replace `typeInfo = { name -> ... }` and `types = { ... }` with `types = listOf(TypeInfo(...), ...)`. Setting `types` resets the cached permissions, as setting `typeInfo` did.
- Admin: a record's page lists, below the form, the records of other collections that point at it, one section per referencing field: a table of them (without the referencing column, each row opening that record) when there are at most the new setting "List Related Records Up To" (`AdminSettings.inlineRelatedUpTo`, default 10; 0 always links), otherwise a link with the count to their list filtered to this record, and a single quiet "Name: none" line when there are none. Collections you can't read are left out. The ⋮ menu and sidebar now hold only the record's actions.
- Admin: each related-records section has "Add" when you may create that type. It opens the new-record form in a dialog with the referencing field set to this record (for a list field, containing it) and shown read-only; after creating, the dialog closes and the section updates.
- Admin: **an endpoint is an action on a record when it takes that model's typed ID** (a value class used as the ID of only that model) as a route parameter or as its whole body, wherever it lives and whatever it is called. An input object that merely contains an ID is not an action. Endpoints taking two models' typed IDs, or a typed ID beside other route parameters, are skipped with a console warning. Untyped IDs (`Uuid`, `String`) are found by name and path as before.
- **Fixed a typed `_id` that names its own type rendering as a reference to itself** in `field`/`fields` on virtual (admin) types and in table columns (`ColumnInfo`); it is the record's key, shown and edited as an ID.
- Admin: after an item action runs, every collection's cache is refreshed, not just the item's, so records the action created or changed elsewhere (a related-records section) show up.
- Demo: `StaffMember` has a typed ID; a new `StaffNote` points at it with `@Reverse("Notes")`, and `POST /staff-members/{id}/welcome-note` ("Add Welcome Note") is offered on each staff member's page.
- **Added `statusChips(on, serializer)`**, a context function on `FormModule`: a chip per `@Status` field with something to say — an enum's display name, the field's name when a Boolean is true or a nullable is set (a nullable enum says its value). Fields hidden for the record say nothing. A `@Status` field of another type is skipped with a console warning. In tables (`ColumnInfo.tableColumn`, so `renderTable` too) a `@Status` column shows the same chip in its cell. New constant `Annotations.Status`.
- **Added `OptionalSectionRenderer`** ("Add / Remove"), now the default for a nullable data class that would otherwise be drawn as plain fields (not value classes, references, enums, collections or types with their own renderer, like `GeoCoordinate` or a date range). Absent, it is an "Add <label>" button that sets the type's `default()` (if that throws: a console warning and no "Add"); present, a section headed by the label with "Remove" and the fields, which keep following permissions and validation. For a saved record, "Add" and "Remove" are offered only when the permissions would let the whole section be assigned, which every rule on a field inside it applies to too (a section whose `city` can't be modified can't be removed, though its other fields stay editable); otherwise an absent section reads "Not set". `NullableRenderer`'s checkbox is disabled likewise. If the default can't be made, "Add" isn't offered (console warning). Read-only, absent reads "Not set". `NullableRenderer`'s checkbox remains the alternative and the default for every other nullable. Registered by the new `registerOptionalSection()` in `defaults()`.
- **Added `OngoingLocalDateRangeRenderer` and `ClosedLocalDateRangeRenderer`** for service-abstractions' `OngoingLocalDateRange`/`ClosedLocalDateRange` (`OngoingLocalDateRange` was briefly `LocalDateRange`, a name `kotlinx.datetime` already uses), registered by the new `registerDateRanges()` in `defaults()`. The editor is start and end dates side by side (stacked when narrow), plus "No end date" for the open-ended type, which clears and disables the end (unticking starts the end on the start day). An end before the start can't be built, so the typed dates stay on screen and the field reports the range's own message ("The range ends on 2026-11-01, before it starts on 2026-12-04.") instead of writing. Views read "December 4, 2026 – January 10, 2027" or "December 4, 2026 onward", dates formatted as the `LocalDate` renderer does on each platform. The simple filter offers a range's `start` and `endInclusive`, never the range itself.
- **A labeled read-only value that is absent or empty reads "Not set"** (null, a blank string, an empty collection or map), in `FormModule.labeledViewWithSwitcher` for every renderer; table cells are unchanged.
- Admin: **a record's page opens read-only.** A header shows a breadcrumb from its list, with the record's ID (unless it is a UUID) and a button copying it, its title, its status chips, and its actions: Edit (when you may update it), the record actions in an "Actions" menu, live/refresh, and Delete. Edit switches to the form with Cancel (discards) and Save (back to reading); `?edit=true` in the URL opens it in the form. Leaving with unsaved changes asks first, including through the browser's back button (needs the matching KiteUI). The actions sidebar is gone, and choosing an action closes the menu before its dialog opens.
- Admin: related records listed inline are in the related type's natural sort; "Name: none" lines are tighter.
- Admin: a table of related records has the list page's column controls (remembered for that relation in `AdminSettings.relatedColumns`) and a link to the same records and columns on their list page.
- Added `FormModule.editableColumns(serializer, columns)`: `renderTable`'s columns, with their editing headers, for drawing any KiteUI `table`.
- Demo: `Racer.status` is `@Status`; `StaffMember` gained `employed: OngoingLocalDateRange` and a `@Status terminatedAt: Instant?`.
- **Added `Renderer.exportTexts(context, values, module)`**: one spreadsheet cell per value, in order, each as a person would type it. It is called once per column, so a lookup covers every row at once. (It replaces `exportText(context, value, module)`, one call per value, which this branch had briefly; breaking only relative to that unreleased version.) The default is `toString()`, and empty for null. Overridden by references (the target's title, `titleOf` its record, all of a column's IDs fetched in one query through the referenced type's `cache().uncached`, 500 IDs per request; "?" for a record that is gone or can't be read, as the admin's cell shows it; empty for none; the raw IDs and one console warning for the column if the lookup throws), enums (display name), Booleans ("Yes"/"No"), dates and times (ISO-style, which spreadsheets read as dates: `2026-12-04`, `2026-12-04 17:10` in the local time zone for an `Instant`, `17:10`), date ranges (`2026-12-04 – 2027-01-10`, `2026-12-04 onward`), `Cents` (`1234.50`, no symbol or separators), nullables (empty when null), lists and sets (elements joined with "; "), value classes (the wrapped value), data classes (their title field, as the table cell shows) and `ServerFile` (its URL). Nullables, value classes, collections and data classes hand the whole column's inner values to the inner renderer in one call, so a reference inside a nullable or a list is still one lookup per column.
- **Added `KSerializer<T>.titleOf(item)`**: what a record is called, its `defaultTitleFields` joined with spaces (moved from the admin, which now uses it from here).
- **Added `exportCsv(module, items, columns)`**: CSV with the table's header names and each cell from its column's renderer's `exportTexts`, called once per column, empty where the row's permissions hide the field (that field's placeholder value is never passed to the renderer). A cell starting with `=`, `+`, `-`, `@`, a tab or a carriage return gets a leading `'` so a spreadsheet keeps it as text rather than running it as a formula, except in a column whose type is a number (Byte through Double), whose minus signs are left alone. `client` now depends on `kotlinx-serialization-csv-durable` for the CSV writing.
- Admin: Export offers "As shown" (the visible columns, worded as the table shows them; the default) and "Raw, re-importable" (every field, as before), each to download or copy. **Export now reads straight from the server**, fixing exports that stopped at the rows the table had loaded (100).
- Admin: **saved views.** "Views" in a list's toolbar saves the current filter, sort, columns and search under a name ("Save current view…", asking before replacing one of the same name), lists the collection's saved views to apply, and renames, deletes and pins them; the button shows the view's name while the list matches it. Pinned views appear on Home as cards with a live count of matching records (search included), opening the list with the view applied. Views are kept in this browser's local storage, per server URL. A view whose collection is gone or whose filter, sort or columns no longer decode is shown disabled with Delete and a console warning, and never breaks the page.
- Admin: **statistics.** Group by references (raw `@References` IDs and typed IDs), shown by the referenced record's title, and by Booleans; `@Status` and Boolean fields come first in the picker. The total and each group's share show beside its count, groups are sorted by count, and the null group reads "Not set". Clicking a group opens the list filtered to the page's filter plus that group, as a filter the simple editor can edit ("is not set" for "Not set"). A Statistics button in the list's toolbar (was in the ⋮ menu) carries the list's filter over, and "Back to list" carries it back. Grouping through a nullable object now steps past its null correctly.
- **`conditionChips` now needs a `FormModule` in context** (`context(form: FormModule)`; breaking for callers, of which the admin was the only one). A chip reads the compared value as the field's renderer exports it, so a reference shows its record's title ("club is Summit Striders 2"; "?" for a record that is gone; the raw ID until the title loads, or if it can't be looked up), and an enum its display name.
- **`friendly()` reads a comparison with null as "is not set" / "is set"** (was "is null" / "isn't null").
- **Added `FormModule.signedIn: Reactive<SignedIn?>`** and **`SignedIn(typeName, id)`**: who is signed in, read when known rather than awaited (default `Constant(null)`). Once it is known, the simple filter's field picker offers "<Field> is me" for each field that references the user's model, and a chip whose value is the user's ID reads "<field> is me". **Added `FormModule.isMeFilters(type)`** (in a `ReactiveContext`; empty until `signedIn` is known): those offers as label and condition, the same `field eq <id>` row the simple filter writes, so it reads back as an ordinary row. `copy()` carries `signedIn`.
- **`@Status` on an `OngoingLocalDateRange` or `ClosedLocalDateRange`** gives "Upcoming" before its start, "Past" after its end and "Active" otherwise (today counts as inside on both ends; an open end is never past), in the header chips and in list cells. A set nullable `Instant` named `…At` says "Terminated" for `terminatedAt` (was "Terminated At").
- **`Instant` read views within 7 days of now read relative to it** ("just now", "3 minutes ago", "in 2 hours" on the same day, "yesterday at 5:10 PM", "tomorrow at 9:00 AM", "4 days ago"), with the full date and time beside them; farther away, only the full date and time. Table cells, editors and exports are unchanged. **Added `nowByMinute`**, the current time updated once a minute; the admin's own copy is gone.
- **Added `renderTable(rowTheme = ...)`**, passed to KiteUI's `tableWindowed`, e.g. to highlight a selected row.
- **The date range editor greys out End while "No end date" is ticked.**
- **A record's issues name the field an editor's own issue is about** ("Employed: The range ends on …, before it starts on …" in a summary of `record.issues()`; under the field it still reads without the label). Each field's editor now reports into its own tree, which reaches the record's as one issue per field.
- Admin: **side by side on wide windows.** From 100rem wide, clicking a row in a list shows the record beside the list (list 2/5, record 3/5) instead of opening it, with the selected row highlighted and its ID in the URL (`?selected=`). The record there is the record page itself, with an "Open full page" link and a close button in its header; deleting it there closes it. However the selection changes (a row, Close, the URL, back and forward) while the record there has unsaved changes, it asks first, and if you decline, the selection (and URL) goes back to that record; leaving the list asks too. While that record is being edited, the list stays side by side even if the window narrows, instead of dropping the edit. Narrower windows open the record as before. The new setting `AdminSettings.sideBySide` (default on) turns it off.
- Admin: **the side pane is there only while in use, and creates records too.** The list has the full width until a row is selected or Add is pressed. On a wide window Add opens the new record's form in the pane (`?new=true`), filled in from the list's filter; adding it shows the created record there, and Cancel goes back to the record selected before, if any. Selecting a row asks before discarding a form with something filled in. Narrower windows open the form as a page, as before.
- Admin: a list's live updates are switched on in its ⋮ menu rather than by a button beside the search.
- Admin: a list's ⋮ menu and the dialogs for adding a related record and for running an action on a record scroll when taller than the window.
- Admin: leaving the new-record page with something filled in asks first, as a record's page does.
- **A reference, email address, phone number or file read on a record's page has no padding**, so its link lines up with the fields around it.
- **A whole record can be read and edited as JSON**: JSON is registered at `Place.Detail` too, for developers. Editing one reports what its fields would have prevented: changing a read-only or hidden field, and breaking an annotation's or the permissions' rules.
- **The JSON editor keeps invalid JSON and reports it as an issue**, so a form can't be saved with it; it showed an error but saved the last valid value. A misspelled field is an issue too, and contextual types use the app's serializers module.
- **Added `FormModule.chosenEditor(context)`**, beside `chosen(context)`. A `rendererMenu` for a `Place.Detail` context is shown whenever there are two options, as a card's is.
- Admin: with Developer Views on, a record's Actions menu has "Show as", for its page and its form alike.
- **The file editor is as tall as a text field** (its preview is a line high) and wide enough to show the file's name.
- Admin: an "<Field> is me" toggle in a list's toolbar for each field referencing the signed-in user.
- Admin: related-record "none" lines line up with the cards' contents.
- Demo: `StaffMember.employed` is `@Status`.
- Admin: **fixed a console error (`$: null`) while permissions load.** The form module's permissions threw instead of waiting for them, which also rebuilt the form module, and every open form, once they arrived. They now wait.
- **A type's permissions that fail in any way leave its fields read-only with one warning naming the type**, including a `TypeInfo.permissions` that throws a `Throwable` other than an `Exception` (such as `ReactiveLoading`) or times out inside itself; these used to leave the fields loading forever without a word. The load being cancelled is not a failure.
- Admin: an item action's dialog and Create wait for the admin's server, form module and the new record's issues to load, instead of failing while they load.
- `renderTable`'s `extraColumns` and `ColumnInfo.tableColumn` follow KiteUI's `TableColumn`, whose header, footer and cells are view slots that can align their content.

### SDK generation

- `CachingSdk` creates each `ModelCache` when it is first read, so Kotlin/JS drops the URLs and models of caches an app never uses, and starting a session no longer requests the permissions of every model. Regenerate your SDK to get this; dropping them also takes a Lightning Server whose `FetcherSdk` generates getters.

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

### WebAuthn

- **WebAuthn now works on Android and iOS**, so `ClientAuthenticator` creates and uses passkeys and security keys there instead of reporting itself unavailable. JVM is still unsupported.
  - **Android** goes through Jetpack Credential Manager, which offers whatever the user's credential providers support. Google Play services covers synced passkeys and FIDO2 security keys over USB and NFC. Android 14+ needs nothing more. To support Android 9–13, add `androidx.credentials:credentials-play-services-auth` to the app; the library leaves it out so apps don't pull in Play services unless they choose to. On those versions `webAuthNAvailable()` returns false on devices without Play services, such as Huawei and Amazon devices, or with a version too old for passkeys. Serve `https://<rpId>/.well-known/assetlinks.json` with the `delegate_permission/common.get_login_creds` relation for the app.
  - **iOS 15+** goes through AuthenticationServices, offering iCloud Keychain passkeys and security keys over NFC, USB-C or Lightning. Add a `webcredentials:<rpId>` Associated Domains entitlement and serve an apple-app-site-association file from the rpId domain.
  - The server's `allowedOrigins` must include `https://<rpId>` for iOS and `android:apk-key-hash:<hash>` for each Android signing key.
  - Passkey autofill (`autofillAvailable()`) is not supported on either platform yet.
- **WebAuthn behaves the same on every platform.**
  - Failures throw a `PlainTextException` whose message depends only on the kind of failure: cancelled, timed out or no usable credential; already registered; not set up for this app; not supported; or other, with the platform's description appended. Previously each platform showed its own error text, such as iOS's "AuthorizationError error 1001".
  - Binary values (attestation object, client data, signature, user handle, large blob) are unpadded base64url on every platform. The JS client used to pad them. The server accepts both.
  - Unknown transports such as `smart-card` are dropped instead of failing the registration in JS, and a missing `authenticatorAttachment` is inferred from the transports instead of crashing.
  - The request's `timeout` is enforced on Android and iOS 16+, failing like a browser's timeout. iOS 15 ignores it, since the system sheet can't be dismissed there.
  - `excludeCredentials` is honored for iCloud Keychain passkeys on iOS 17.4+, so registering an existing passkey again fails as already registered instead of replacing it. Earlier iOS versions only apply it to security keys.
  - `Silent` mediation only offers credentials already on the device on iOS 16+, as it does on Android.
  - iOS supports the `largeBlob` extension from iOS 17, and reports `credProps` only when the server asks for it.
  - Asking to read and write a large blob at once is rejected as not supported, as browsers do.
  - The JVM stub throws the not-supported failure instead of `TODO()`.
- **Fixed the JS client ignoring the server's `rpId` and `hints` when signing in.** It set `rp` instead of `rpId`, so browsers fell back to the page's own domain, which fails when the app runs on a subdomain of the rpId. The `PublicKeyCredentialRequestOptions` external now has `rpId` and `hints` in place of `rp`.
- **Fixed the JS client writing a large blob as the UTF-8 bytes of its base64 text.** It now writes the decoded bytes, as the model documents and Android does.
- **Fixed the JS client crashing on a large blob read**, which reports no `written` flag.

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
