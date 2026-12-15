# Admin usability ideas

Goal: the generic admin should be nearly as usable as an app we would build by hand, with as little model
annotating as possible. These ideas come from comparing hand-built screens to their models in tcg-accounting,
usbe-ar26299, lightning-time-tracker, human-relay and instaclub.

Two rules for everything here:
- Infer from types, permissions, indexes and data first; annotations only override.
- Metadata never breaks anything. What the admin can't understand it warns about in the console and skips.

Status: **planned** has an approved design, **open** is recorded and may be picked up, **declined** was
considered and turned down (with the reason).

## Planned

None at the moment.

## Done

| Idea | Where |
|---|---|
| Field-level rendering: `fieldForm`/`fieldView(on, path)` / `fieldsForm`/`fieldsView(on, paths)` | forms |
| Server permissions hide and lock individual fields | forms |
| Validation issues under each field, shown after a submit attempt (after leaving a field still waits for a focus-lost hook) | forms, kiteui |
| Table with weighted/fixed columns, sticky columns, stacked narrow layout, computed columns | kiteui L2, forms |
| Simple condition editor (field, operator by type, value) and condition chips | forms |
| Reverse relations on the parent, inline when few and a counted link when many; `@Reverse` names them | service-abstractions, forms, admin |
| Record actions from custom endpoints, inferred from typed IDs (no `actsOn`) | admin |
| "Add" from a related-records section, prefilled with the parent | admin |
| Detail page reads first; pencil to edit; Save/Cancel bar; unsaved-changes guard (browser back too); record header | admin, kiteui |
| `@Status` fields shown as chips beside the title and in lists | service-abstractions, forms |
| Optional embedded objects as "Add …" / "Remove" instead of a checkbox | forms |
| `OngoingLocalDateRange` and `ClosedLocalDateRange` types with editors | service-abstractions, forms |
| "Not set" for nulls and empty values in read-only views | forms |
| Copy button on the record's ID (detail page header) | admin |
| Export as shown: each column's renderer supplies spreadsheet text | forms, admin |
| Saved views (filter, sort, columns, search) in local storage; pinned ones on Home with live counts | admin |
| Statistics page: group by references, shares, click a group to open its rows | admin |
| Master-detail on wide screens: the record beside the list from 100rem, selection in the URL | admin |
| "Mine" filter: "<Field> is me" in the simple filter and as a toolbar toggle (not yet a saved-view preset) | forms, admin |
| Status from a date range: Upcoming / Active / Past chip (no filter yet) | forms |
| Relative times on read views of timestamps within a week (countdowns elsewhere still open) | forms |

## Open

### Views of a collection
- **Board view.** Columns per value of an enum field; dropping a card changes the value; count per column;
  show/hide columns; optional second grouping inside columns. Offered beside the table for any model with an
  enum. (time tracker's main screen)
- **Cards or gallery instead of rows** when a model has an image, a title and a description. (usbe, instaclub)
- **Tree view** for a self-reference or an ID that contains its parent's ID: lazy expand, add child on a node,
  deep-link to a node. (usbe, time tracker)
- **Map view** when a model has a coordinate. (TCG locations, time tracker trips)
- **Calendar or deadline feed** from date fields. (usbe)
- **Bulk selection.** Select rows or "all matching the filter", then run an action. (usbe, TCG)
- **Inline quick-add row** when creating needs only one or two values. (human-relay)
- **Last child or child count as a column** on the parent's list. (human-relay, instaclub)
- **Hide from my list**, per user. (usbe)

### Finding things
- **Command palette.** One shortcut searches every collection's title fields and the navigation. (time tracker)
- **Keyboard shortcuts** for search, list movement and open. (time tracker)
- **Tenant scoping.** A reference repeated on most models (organization) becomes "pick one, then every list is
  filtered to it", with navigation grouped under it. (human-relay, TCG)
- **Navigation entries that are pre-filtered lists.** Covered by pinned saved views. (usbe)
- **Recently viewed and favourites.** (time tracker)

### On a record
- **Change history.** Before and after per change, who and when; a per-user "recent actions" page. Needs a
  log endpoint on the model. (usbe on about 20 screens, time tracker)
- **Activity feed.** Time-stamped child records on the parent as a feed instead of a table. (human-relay,
  time tracker)
- **Members panel for join tables.** Two references and a role: pick the user by email, choose the role,
  remove. (human-relay, instaclub, TCG)
- **Attach existing records** to a parent through a nullable reference, beside "Add new". (time tracker)
- **Smaller create form.** Ask only for required and unchangeable fields, then open the full page. (usbe, TCG)
- **Duplicate / create from this record.** (human-relay, TCG "copy placement")
- **Danger zone.** Destructive actions in their own section, with the consequences spelled out from the
  reverse relations. (human-relay)
- **Secrets.** Endpoint results shown once with Copy; masked-but-writable fields as "replace" inputs.
  (human-relay, instaclub)
- **Rollups.** Sum of a child field against a parent target ("60% of estimate"). (time tracker)
- **State banner and submit checklist.** List what blocks submitting, with links to each problem. (usbe)
- **Pending request with Accept / Reject.** (instaclub, TCG requests)

### Editors and display by type
- Duration with units; choice of "1h30m" or "1:30". (instaclub, time tracker)
- Colour swatch for colour strings; icon preview. (instaclub)
- Map pin for coordinates. (instaclub)
- Time zone picker. (instaclub)
- Image gallery editor for sets of files: thumbnails, max count, camera on mobile, upload progress.
  (instaclub, usbe)
- Small option sets as chips or cards instead of a dropdown, with unavailable options disabled. (instaclub)
- Sets of references as chips with a searchable "+". (usbe, TCG)
- Markdown editor. (usbe)
- HTML shown sandboxed; URLs as links; image URLs as previews; maps as key = value. (human-relay)
- Enum on/off and rename per organization (`Set<Enum>` plus a name map). (time tracker)
- Ordered enums offered only up to the editor's own level. (usbe)
- Specialised renderers, each a sensible default in some places and an offered alternative in others:
  - a data class whose fields all share a type (a week of days): a grid
  - a sequence of nullable events (reported, received, approved): a stepper
  - a date or date range across a collection: a calendar or timeline
  - an enum across a collection: a board; its counts as a bar
  - money across a collection: a column total; one amount against another as a progress bar
  - name, email and phone together: a contact block
  - an address: a postal block, with a small map when coordinates exist
  - located records across a collection: a map with pins
  - images across a collection: a gallery
  - a reference to the same type (a parent): a tree
  - a number between bounds: a bar or percent
- Standard types in Service Abstractions for the shapes above that recur in every app, such as a contact
  (name, email, phone) and a postal address, so a renderer can be registered once for the type and no
  model has to be recognised by its field names. (owner's suggestion)

### Developer renderers behind a setting
An audit (`tmp/renderer-research-2/option-audit.md`) found JSON offered as an alternative for every kind of value,
Hex on every Int and Long, and "Fields" on single-value types such as an email address. These are useful to
developers and are never the default, so they stay; the idea is to mark a renderer as developer-oriented and let a
setting decide whether a user is offered them in the switcher.

### Splitting or sizing renderers
`columnWidth` is a fact about a table cell, yet field row-fitting in `fields.kt` borrows it, which has produced silly
layouts; and cell rendering, cell editing and export all sit on the full-size `Renderer`. Two shapes were discussed.
Nothing is built; to be revisited.
- **Two interfaces and two registries:** a full-size `Renderer` (form, view, its own field width) and a `CellRenderer`
  (cell view, compact editor, column width, export). A type with no cell renderer shows its full view behind a menu
  button or dialog, as now.
- **One interface whose renderers declare a size** (compact or full), fields preferring full and cells preferring
  compact. The owner's verdict: size-based picking could often pick the wrong thing, and there is no describable
  algorithm for the right pick; too big a hop for now.

### Research directions
- **Design first, extract rules after.** Take real models from several projects, let agents design the best UI
  for each one by hand with no demand that it generalise, then question them about why each choice was made and
  turn the reasons into rules. Check the rules by regenerating those screens, and screens for models nobody
  designed, from the rules alone. (owner's suggestion; studies so far asked designers for rules up front, in
  `tmp/renderer-research-2` and `-3`)

### Small touches
- Copy buttons on tokens and links, and on IDs elsewhere than a record's header. (human-relay, usbe)
- Initials avatar when a person has no image. (instaclub, time tracker)
- Empty states that say what to do, taken from the model's description. (human-relay)
- Live lists wherever the endpoint has updates. (human-relay)
- Autosave as an option. (time tracker)
- CSV import with a downloadable template, per-row errors, and matching on unique fields. (usbe)
- Charts chosen from the column types on the statistics page. (usbe)
- Theme and logo from the tenant's own fields. (instaclub)
- Label and help text lookup for translation. (TCG; set aside for now)

## Declined

- **Dated history** (current card, history table, "new version" for date-ranged child records): too specific
  to one project.
- **Searching text fields that aren't visible columns:** search should relate to what is on screen.
- **Defaulting lists to "active only" from a field named `archived`:** not inferred from names.
- **"Blank means none" for optional sections:** silently discards a half-filled section.
- **Hiding bare Uuid fields:** the rule never worked and was removed.
- **Matrix editors and multi-record wizards** (attendance grid, placement wizard, send preview): where
  hand-built screens were mostly bespoke.
