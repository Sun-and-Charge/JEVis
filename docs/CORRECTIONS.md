# Traceable corrections (R11)

Tenders ask that a corrected measured value stays traceable: the original value, the corrected value, when, by whom
and why, visible and exportable; and that manual entry and imports are checked for overflow and outliers.

Until R11 the server overwrote a sample in place (`SampleTable.insertSamplesChunk`: `INSERT … ON DUPLICATE KEY
UPDATE value, note`) and deleted samples without a trace; the user log only held "row, count, time range". Only the
review action "Ignorieren" kept the old value as note text, and the Control Center "Benutzerwert" kept the raw value
in a "User Data" child without user or reason.

User decisions 2026-12-09: a **new database table** written centrally by the server; a **reason is required** for
correcting or deleting an existing value in the web app and the Control Center; the history is **kept as long as the
row**; extras: an **overview per site and period with CSV/XLSX export**, **plausibility checks in the CSV import**
and the **display in the Control Center**. Translating the clean-data substitution flags (limit, gap, overflow) comes
with R12.

## Data model

Flyway `V18__Sample_History.sql` (portable MySQL 8.4 / MariaDB 10.11, like V14/V17):

```sql
CREATE TABLE IF NOT EXISTS `sample_history`
(
    `id`         bigint(20)    NOT NULL AUTO_INCREMENT,
    `object`     bigint(20)    NOT NULL,             -- the data row
    `attribute`  varchar(255)  NOT NULL,             -- always "Value" for now
    `timestamp`  datetime      NOT NULL,             -- the sample's time stamp (UTC, as in `sample`)
    `kind`       varchar(16)   NOT NULL,             -- UPDATE | DELETE
    `old_value`  varchar(2048)          DEFAULT NULL,
    `old_note`   varchar(1024)          DEFAULT NULL,
    `new_value`  varchar(2048)          DEFAULT NULL, -- NULL for DELETE
    `new_note`   varchar(1024)          DEFAULT NULL,
    `changed_at` datetime(3)   NOT NULL,
    `user_id`    bigint(20)    NOT NULL,
    `user_name`  varchar(255)           DEFAULT NULL,
    `reason`     varchar(1000)          DEFAULT NULL,
    `source`     varchar(32)   NOT NULL,             -- see below
    PRIMARY KEY (`id`),
    KEY `idx_sample_history_row` (`object`, `attribute`, `timestamp`),
    KEY `idx_sample_history_changed` (`changed_at`),
    CONSTRAINT `fk_sample_history_object` FOREIGN KEY (`object`) REFERENCES `object` (`id`) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8;
```

The foreign key removes the history when the row is deleted for good (recycle bin emptied); a row in the recycle bin
keeps it. `user_name` is kept so that the entry stays readable when the user object is gone.

`source` values: `web:entry` (manual entry / reading overwrite), `web:review` (review "Korrigieren"/"Ignorieren"),
`web:import` (CSV import with "Überschreiben"), `web:admin` (object tree history: value / "Zeitraum löschen"),
`web:delete` (delete a manual value), `cc` (Control Center through REST v1), `app` (Sun and Charge app), `api` (any
other REST v1 client).

## When the server records

Central in `SQLDataSource` around `setSamples` and `deleteSamplesBetween` / `deleteAllSample` (new
`SampleHistory` helper in `org.jevis.commons.ws.sql`, one `SELECT` of the existing samples per written chunk by time
range, then a batch insert into `sample_history` in the same connection):

- only the attribute **"Value"** of objects of the classes **Data, String Data, Base Data** and their heirs (raw
  data); not Clean Data, Math Data, Forecast Data or other derived rows, not files;
- only rows that are **not a calculation output** (target of an "Output" object), because JECalc rewrites those;
- only logins of people: auth method `ACCESS_TOKEN`, `SESSION` or `BASIC`; **not `API_KEY`** (services such as
  JEDataCollector, JEDemo, JECalc write in bulk and re-import unchanged values);
- an **UPDATE** only if a sample existed at that time stamp **and** its value or note changes (re-sending the same
  value records nothing); writing a new time stamp is no correction;
- a **DELETE** per deleted sample of a range (old value and note kept);
- not for the internal deletes of derived rows (`resetDependents`, "Neu berechnen", trim of "Last Run"): they never
  touch raw rows, and the helper is not called from there.

Reason and source come with the request:

- web endpoints: body field `reason` (string, max. 1000) as listed below; source set by the endpoint;
- REST v1 `POST /objects/{id}/attributes/{att}/samples` and `DELETE …/samples`: optional query parameters
  `reason=…` and `source=cc|app|api` (default `api`); v1 does **not** require the reason (old clients and the app keep
  working); the Control Center always sends one.

## Required reason (web app)

The server answers `400 { "error": "reasonRequired" }` when an existing value would be changed or deleted without a
non-blank `reason`:

| Endpoint | Reason needed when |
|---|---|
| `POST /web/rows/{id}/values` (manual entry, also reading page and review "Korrigieren") | a sample exists at the aligned time stamp (the overwrite warning case); the warning answer `409` now also says `reasonRequired: true` |
| `DELETE /web/rows/{id}/values?timestamp=…&reason=…` | always |
| `POST /web/readings/review/{meterId}` action `IGNORE` | always (the existing `comment` is the reason, now required); `CONFIRM` changes no value and needs none |
| CSV import apply with `conflicts: "overwrite"` | at least one conflict is overwritten (`reason` in the apply body, one reason for the whole import) |
| object tree history: write a value at an existing time stamp, "Zeitraum löschen" | always for delete; for a write when it overwrites |
| meter exchange (`…/exchange`) | never (writes new time stamps; an exchange at an existing time stamp is an overwrite and needs `reason`) |

Readings written for the first time need no reason.

## Reading the history

- `GET /web/rows/{id}/corrections?from=&until=&lang=` (read right on the row) →
  `{ rowId, name, unit, corrections: [{ id, timestamp, kind, oldValue, oldNote, newValue, newNote, changedAt, user,
  reason, source }] }`, newest change first. Values are formatted like the row history (decimals of the row/meter);
  the raw strings stay in `oldRaw`/`newRaw`.
- Row histories get a marker: `GET /web/registers/objects/{id}/history` and the object tree attribute history add per
  sample `corrected: n` (number of history entries at that time stamp, omitted when 0).
- Analysis data (`/web/analyses/{id}/data`, preview, dashboards): each series of a raw row gets
  `corrected: [<timestamps>]` within the requested period; a series of a Clean Data row gets the time stamps of its
  raw parent mapped to the periods shown (`corrected` lists the period starts that contain a corrected raw value).
- Overview: `GET /web/corrections?site=&from=&until=&user=&kind=&source=&q=&offset=&limit=&lang=` → corrections of
  all rows the user may read below the site (all sites without `site`), sorted by `changedAt` desc, with row name,
  path and unit; `total` for paging; `from`/`until` filter `changedAt` (default: the last 90 days).
- Export: `GET /web/corrections/export?…same filters…&format=csv|xlsx&lang=` → all matching rows (no paging, max.
  100 000), columns Standort, Datenreihe, Pfad, Einheit, Zeitpunkt des Werts, Art, Alter Wert, Neuer Wert, Alte Notiz,
  Neue Notiz, Geändert am, Benutzer, Grund, Quelle. CSV with `;`, German decimals for `lang=de`; XLSX via POI like the
  other exports.
- REST v1 for the Control Center: `GET /objects/{id}/attributes/{att}/history?from=&until=` (read right) → the same
  entries unformatted.

## CSV import plausibility

The import preview (E10.4) checks the values of each target row like the manual entry (`ResourceWebEditValues`):

- counter rows (Clean Data child with "Conversion to Differential"): a value lower than the previous value (in the
  file or the last stored value before it) → warning "Zählerstand fällt";
- rows with "Limits Enabled": value (or, for counters, the difference) outside the limits of "Stufe 1" → warning
  "außerhalb der Grenzwerte";
- the preview lists per row the number of warnings and the first five (time stamp, value, text); the apply needs
  `confirmWarnings: true` when there are warnings (`409 { warnings }` otherwise). Overwritten conflicts need `reason`
  (above).

## Web app

- Row history (meters, base data, object tree): corrected values with a marker "korrigiert"; a click opens the list
  of changes of that time stamp (old → new, Art, Benutzer, Zeitpunkt, Grund).
- Value entry, reading page, review: when an existing value is overwritten or deleted, a required field
  **"Grund der Korrektur"** (the overwrite warning shows it; "Trotzdem speichern" stays disabled while empty).
- Analysis table and chart tooltip: corrected values marked (small dot / "korrigiert") with the same detail on click.
- New page **Betrieb → Korrekturen** (`/corrections`): filters site, period, user, kind, source, search; table;
  buttons "CSV" and "Excel"; visible to everyone, lists only readable rows.
- CSV import: warnings per row in the preview, confirm box, reason field when overwriting.

## Control Center

- Every place that overwrites or deletes values asks for a reason first (one small dialog "Grund der Korrektur"):
  sample table editor (change, delete), `EnterDataDialog` when the time stamp exists, delete dialogs of the tree
  ("Alle Werte löschen", "Werte im Zeitraum löschen"), CSV import with overwrite, analysis "Benutzerwert". The CC
  sends `reason` and `source=cc` with the v1 calls (`JEVisDataSourceWS`, new optional overloads).
- Sample table: column "Korrektur" with a marker; double click / context menu "Änderungsverlauf" shows the history of
  that time stamp; analysis table: marker and tooltip.

## Sun and Charge app

Unchanged for now: its v1 writes are recorded with `source=api` and no reason. With the register work after the iOS
step it sends `source=app` and a reason when it overwrites.

## Not in R11

Translation of clean-data substitution flags and marking of interpolated values (R12); correction history of other
attributes (configuration changes stay in the user log); a "restore old value" button (possible later from the
history).

## Demo and manual

Live demo after deploy (dry run + OK): three corrections on "Händische Monatsdaten" (one typo corrected, one value
deleted, one review "Ignorieren"), each with a reason, by demo-verwalter where rights allow. Manual: web app pages
values/readings (reason field, marker), new page "Korrekturen" with export, Control Center value table and import.

## As built (server, details beyond the contract above)

**Recording** (`SampleHistory`, `SQLDataSource`)
- Per request `SQLDataSource.setCorrection(reason, source)` sets reason and source for all following writes and deletes;
  the web endpoints call it through `WebEdit.Store.correction` / `WebObjects.Env.correction`. Default source without a
  call: `api`. The reason is trimmed and cut to 1000 characters (no 400 for longer texts).
- "Unchanged": same text, or both numbers with the same value (`12.50` = `12.5`); a null and an empty note are equal.
  A manual entry always writes a new note (`Manuelle Dateneingabe <time>`), so re-entering the same value at an
  existing time stamp is recorded (it needs a reason anyway).
- Calculation outputs: the first target of the latest "Output" sample of every "Output" object outside the bin,
  read once per request when a recorded write happens.
- `historyApplies(object, attribute)` (raw row, "Value", not an output, table exists) decides where the web app needs
  a reason; `recordsHistory` additionally needs a person's login. Without the table (V18 not applied) nothing is
  recorded and no endpoint fails; the check is repeated once a minute.
- Undo writes after a failed request (meter exchange rollback, review "Ignorieren" restore) are not recorded
  (`setHistorySuppressed`); entries of writes that were undone stay.
- A failing history insert is logged; the value write itself is not rolled back.

**Endpoints**
- `POST /web/rows/{id}/values` and `POST /web/readings/{meterId}`: body `reason`; optional `source: "web:review"`
  (review "Korrigieren"), any other value counts as `web:entry`. Order: warnings `409` (with `reasonRequired: true` when
  a sample exists at the time stamp) unless `confirm`, then `400 reasonRequired`.
- Review `IGNORE`: `comment` is the reason (body `reason` is accepted as well); the check comes after the `409` of a
  changed listed value. Source `web:review`.
- `DELETE /web/rows/{id}/values?timestamp=&reason=`: source `web:delete`.
- Meter exchange: `reason` in the body, needed when any of the written samples (main row or a register, at the
  exchange time or one second before) exists; source `web:entry`.
- Object tree: `PUT objects/{id}/attributes/{name}` body `reason`, `DELETE …/samples?…&reason=`; only for attributes
  that are recorded (else no reason needed); source `web:admin`.
- Dashboard value editor (`POST /web/dashboards/{id}/widgets/{uuid}/value`): passes body `reason` to the manual entry.
- CSV import: preview rows get `warnings` (count) and `firstWarnings: [{timestamp, value, code, text}]` (max. 5;
  `code` `COUNTER_FALLING` | `OUT_OF_LIMITS`). Apply: `409 {warnings: [{column, target, count, first}],
  reasonRequired?}` without `confirmWarnings: true`; then `400 reasonRequired` when `conflict: "overwrite"` meets
  existing values without `reason`; source `web:import`. Warnings only for "Value" of raw number rows, on the values
  that are written (kept conflicts are left out); counters compare with the last stored value up to 366 days before
  the first one; limits of "Stufe 1" when "Limits Enabled" is not off (as the manual entry).
- `GET /web/rows/{id}/corrections?from=&until=`: `from`/`until` filter the time stamps of the values (ISO, site zone);
  for a Clean/Math/Forecast Data id the corrections of the nearest readable raw row above it (`rowId` is that row).
  Entries: `{id, rowId, name, path, unit, site, timestamp, kind, oldValue, oldNote, newValue, newNote, oldRaw, newRaw,
  changedAt, user, userId, reason, source}`; values formatted with the row's "Decimal Places" (`ValueFormat`, default 2)
  in the language (`de`: `1.234,50`); when old and new value would look the same with
  them, both get as many more digits as show the change (`3.024,2999999999997` → `3.024,3`, also in the export); times ISO in the site's zone.
- `GET /web/corrections`: answer `{total, offset, limit, from, until, corrections, users}`; `users` = the user names of
  all readable entries of the period (for the filter); `user` matches the user name or id; `kind` UPDATE|DELETE (400
  otherwise); `q` searches row name, path, site, reason, user, values and notes; `until` as date = end of that day;
  default `limit` 100 (max. 1000). At most 200 000 entries of the period are read before the rights filter.
- Export: file `Korrekturen_<date>.csv|xlsx` (`Corrections_…` for other languages); CSV with UTF-8 BOM, `;`, values
  without grouping and with the row's decimals, times `dd.MM.yyyy HH:mm:ss` (`yyyy-MM-dd HH:mm:ss` in English), kind
  "Geändert"/"Gelöscht", source in words ("Web: Werteingabe", "Control Center", …). XLSX: values as numbers, times as
  dates.
- Markers: analyses and previews put `corrected: [ms]` next to `rowClass`/`canAddNote` on the row (not for pie rows);
  dashboards on series rows of chart widgets. Clean data: each corrected raw time stamp is mapped to the latest shown
  sample time stamp at or before it.
- REST v1 `GET /objects/{id}/attributes/{att}/history?from=&until=` (`yyyyMMdd'T'HHmmss` UTC or ISO): array of
  `{id, object, attribute, timestamp, kind, oldValue, oldNote, newValue, newNote, changedAt, userId, user, reason,
  source}`, times ISO UTC; `403` without read right; empty without V18.
