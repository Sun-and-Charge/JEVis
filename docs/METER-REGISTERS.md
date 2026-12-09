# Meters with several registers (R05)

A meter can have more than one register: an electricity meter with HT and NT (e.g. for a heat pump), a heat meter
with energy, volume, flow and return temperature from its M-Bus records, a water meter with two counters. Until R05 a
meter had exactly one data row (the first target of its "Online ID"). User decisions 2026-12-04: registers are child
objects of the meter; server, web app and Control Center now, the Android app later (it keeps reading the main
register); only counter registers are read by hand; registers can be taken over from the channels of any data source.

## Data model

New class **"Meter Register"** (de "Zählwerk", `var/classes/MeterPlugin/Meter Register.json`, i18n
`var/i18n/MeterPlugin/MeterRegister.json`, constants `JC.MeterRegister`), allowed below "Measurement Instrument" and
all its subclasses (OK_PARENT, inherited by heirs). Object name = name of the register ("HT", "Energie", "Vorlauf").

| Attribute | Type | Meaning |
|---|---|---|
| Code | text | OBIS code (`1-0:1.8.1`), M-Bus record, value index or node id; free text |
| Target | object target (`<id>:Value`) | the register's raw data row (class Data or Base Data for manual reading) |
| Kind | text | `TOTAL`, `HT`, `NT`, `ENERGY`, `VOLUME`, `FLOW`, `TEMPERATURE`, `OTHER` (empty/unknown = `OTHER`) |
| Counts to Consumption | boolean | the register is part of the meter's consumption (HT + NT, but not the total register) |
| Decimal Places | integer | decimals shown for the register's row; empty = "Decimal Places" of the meter |
| Remarks | text area | |

Rules (pure logic in `org.jevis.commons.object.MeterRegisters`, unit-tested):

- **Main register** = the row of the meter's "Online ID" (unchanged). A "Meter Register" whose Target is that same
  row describes the main register (name, code, kind); without one the main register has no code and kind `OTHER`
  (name: the row's name). All other "Meter Register" objects are additional registers. Two registers with the same
  row: the first by id counts, the rest are ignored (and flagged `duplicate` in the editor).
- A meter **without** "Meter Register" children behaves exactly as before R05 (no `registers` in any answer).
- **Read registers** (`MeterRegisters.isRead`): kinds TOTAL, HT, NT, ENERGY, VOLUME, and OTHER when its row is a
  counter ("Conversion to Differential"). FLOW and TEMPERATURE are never read by hand: they are shown with their last
  value. The main register is always read (as before), whatever its kind.
- **Counts to consumption** default for new registers (`defaultCounts`): HT, NT, ENERGY yes; TOTAL only without HT/NT
  on the meter; VOLUME only without an ENERGY register; others no. Stored per register, the user can change it.
- **Order** of registers in all answers: main register first, then by kind (TOTAL, HT, NT, ENERGY, VOLUME, FLOW,
  TEMPERATURE, OTHER), then name.

## Costs and HT/NT

An HT or NT register row holds only HT or NT consumption, so cost templates (TRC) use the register rows as inputs
directly, **without** the R06 time split (`tariffZone` empty). The R06 split by "HT Times" stays for meters with a
single register. docs/COST-CALCULATION.md says so.

## Web service

All rules of E1/E5/E8 apply (server-side rights, `400 {messages}`, `409` with warnings unless `confirm`,
`logUserAction` with `web:<action>`, deletes to the recycle bin).

### Registers in `GET /web/readings` (E8.1, additive)

A meter with registers gets `registers` (absent otherwise); the top-level `row`, `readings`, `expected`, `due`,
`suggestedTimestamp`, `problem` stay those of the main register, except the meter's `due`, which becomes the most
urgent `due` of its read registers (OVERDUE > DUE > OK > NONE).

```json
"registers": [
  { "id": 7001, "name": "HT", "code": "1-0:1.8.1", "kind": "HT", "main": true, "read": true,
    "countsToConsumption": true,
    "row": { …as the meter's row… }, "due": "DUE", "suggestedTimestamp": "…", "expected": { … },
    "readings": [ … ], "problem": null },
  { "id": 7002, "name": "NT", "code": "1-0:1.8.2", "kind": "NT", "main": false, "read": true, … },
  { "id": 7003, "name": "Vorlauf", "code": "…", "kind": "TEMPERATURE", "main": false, "read": false,
    "row": { … }, "due": "NONE", "expected": null, "readings": [ …last values… ], "problem": null }
]
```

- `id`: the "Meter Register" object, `null` for a main register without its own object. `row`, `readings`,
  `expected`, `due`, `suggestedTimestamp`, `problem` per register exactly as for the meter (same problems
  `NO_TARGET`/`NOT_READABLE`/`NOT_MANUAL`/`AUTOMATIC`; decimals = register's "Decimal Places", else the meter's, else
  the row's). Registers with `read: false` have `due: "NONE"` and `expected: null`.
- `GET /web/readings?round=` (E8.2): `doneInRound` = every read register that is not `AUTOMATIC` and has a usable row
  has a reading in the round's window.

### `POST /web/readings/{meterId}` (E8.1, additive)

Body may carry `"row": <row id>` = the row of one of the meter's registers (default: main register). Everything else
(alignment, warnings, expected-value warning, note, log) per that row. `400` when `row` is not a register row of the
meter or its register is not read (`read: false`). Photos stay per meter (one photo at the timestamp of the reading).

### Meter exchange `POST /web/registers/meters/{id}/exchange` (E5, additive)

For a meter with registers the body carries `"registers": [{ "row": <id>, "oldReading": n, "newReading": n }]` for
the read registers other than the main one (top-level `oldReading`/`newReading` stay the main register's). Every read
register with a Data/Base Data row must be listed (`400` "Zählerstände für alle Zählwerke angeben" / "Readings for
all registers required"), each needs the write right on its row (`403`). Each row gets the same two samples as the
main row (old at `timestamp − 1 s`, new at `timestamp`, note `Meter Tausch`), plausibility warnings per register
(prefixed with the register name), dependent rows reset per row. All or nothing: a failure writes nothing (rows
written before the failure are rolled back). `201` `{ rowId, samples, registers: [{ row, samples }], warnings }`.
`GET /web/registers/meters` rows carry `exchangeRegisters` (the read registers with row id, name, unit, last value)
for the dialog.

### Reading rounds and route sheet (E8.2)

- Done state of a meter in a round: as `doneInRound` above. `last` of a round's meter stays the main register.
- Route sheet PDF: below the meter line one line per additional read register (register name and code, unit, last
  reading, expected range, empty boxes). Non-read registers are not printed.
- Mails (E8.3) and push (R10) count meters, unchanged.

### Review (E8.5)

Every read register row is checked like a meter row. Items of a register carry `register: { id, name, code, kind }`
(absent for meters without registers and for the main register); `POST /web/readings/review/{meterId}` takes
`"row": <id>` (default main) to name the register.

### Meter list `GET /web/registers/meters` (W4.3, additive)

Each meter row with registers gets `meterRegisters`: `[{ id, name, code, kind, main, read, countsToConsumption,
decimals, remarks, version, row: { id, name, unit } | null, last: { value, timestamp } | null, duplicate }]`, in the
order above, plus `canEditRegisters` (create right for "Meter Register" below the meter **and** write right on the
meter).

### Editing registers

- `POST /web/registers/meters/{id}/meter-registers` body `{ name, code, kind, rowId, countsToConsumption,
  decimals, remarks }` → `201` the register (as in `meterRegisters`). Name required (≤ 128), kind one of the list,
  `rowId` a readable row of the row-picker classes (Data, Clean Data, Base Data, Math Data, Forecast Data, String
  Data) or `null`; decimals 0–10 or `null`; `countsToConsumption` missing → `defaultCounts`. Needs create right for
  "Meter Register" below the meter. Logged `web:meter-register-create`.
- `PUT /web/registers/meters/{id}/meter-registers/{registerId}` same body + `version` (newest sample time of the
  register's attributes, ISO, or `"none"`); `409` with the current register on mismatch. Rename via `name`. Write
  right on the register. `web:meter-register-save`.
- `DELETE /web/registers/meters/{id}/meter-registers/{registerId}?version=…` → recycle bin (delete right). The data
  row is not touched. `web:meter-register-delete`.

### Take over from the data source: `GET /web/registers/meters/{id}/meter-registers/candidates?lang=de`

Proposes registers from the channels next to the channel that writes the main register (or an existing register):

1. Channels = objects whose class ends with "Channel" or "Data Point" or is "SQL Request", with a target
   ("Target", "Target ID", "Target Id") pointing to a row of the meter (main or register).
2. Siblings = readable objects with the same parent and class as such a channel, whose target row is readable and
   not yet a register row of the meter.
3. `MeterRegisters.channelKey` of every channel gives device and code: MSCONS "Messlokation|OBIS" (device = market
   location, code = OBIS); CSV/XML/XLSX "Mapping Identifier" (device) and "Value Index"/"Value Identifier" (code);
   other drivers the first of "Node ID", "Trend ID", "Data Point Path", "Source Id", "Value Column", "Index" (code =
   the value, device = its part before the last separator). A channel that writes one of the meter's own rows
   counts as `DEVICE` even without a device key; a sibling is `DEVICE` when its device equals the device of such a
   meter channel, else `SOURCE`.
4. The meter's own channel rows are proposed too when the main register has no "Meter Register" object yet
   (`main: true`), so the main register gets its code and kind.

```json
{ "candidates": [
  { "channel": { "id": 9101, "name": "1.8.2", "className": "MSCONS Data Point" },
    "row": { "id": 2002, "name": "Strom NT", "unit": "kWh" }, "code": "1-1:1.8.2", "kind": "NT",
    "name": "NT", "countsToConsumption": true, "match": "DEVICE", "main": false } ],
  "canCreate": true }
```

`kind` = `MeterRegisters.guessKind(code, unit)`, `countsToConsumption` = `defaultCounts` over the existing and all
`DEVICE` candidates, `name` = the code's tariff (`HT`/`NT`) or the row's name. Sorted `DEVICE` first. The client
creates the chosen ones with the `POST` above (web: `DEVICE` preselected, `SOURCE` not).

### As built (web service, details beyond the contract above)

- `canEditRegisters` is sent on **every** meter row of `GET /web/registers/meters` (also without registers), so the
  first register can be added. `meterRegisters` and `exchangeRegisters` only on meters with registers.
- `exchangeRegisters` = the read registers other than the main one with a readable "Data"/"Base Data" row:
  `[{ row, id, name, code, kind, unit, last: { value, timestamp } | null }]`.
- Registers with `read: false` accept a readable row of any class (no `NOT_MANUAL`), are never `AUTOMATIC`, and show
  their last values (`suggestedTimestamp` null). Read registers follow the meter rules.
- A main register without own object exists only when the meter has an "Online ID"; its `countsToConsumption`
  follows the rule of a total register (counts unless HT/NT registers exist).
- `POST /web/readings/{meterId}` accepts `row` = the main row (the web app sends `row` for every register).
- Exchange: the timestamp may carry an offset (`2026-12-09T00:00:00.000+01:00`, Joda `toString()` of the Control
  Center). Required are the read registers of `exchangeRegisters`; entries for other read registers (rows without
  manual values) are ignored, entries for rows that are no read register of the meter give `400`. The `409` answer
  echoes `registers`. Rollback deletes the written samples and writes back the samples they replaced.
- Create/PUT: missing or empty `kind` = `OTHER`; `code` at most 200 characters; `400` when `rowId` already is the row
  of another register of the meter (a main register without own object may get one). PUT without
  `countsToConsumption` keeps the stored value; only changed attributes get a new sample. `409` body = the current
  register in the format of `meterRegisters`. The `version` of a register without samples is `"none"`.
- Candidates are sorted main first, then `DEVICE`, then by code (else name).
- Rounds: registers filled automatically do not block `doneInRound` and are not printed on the route sheet.
- Review: `POST /web/readings/review/{meterId}` with the row of a register that is not read gives `400`.

## Web app

- **Meters page** (`RegisterView`, meter details): section "Zählwerke" listing the registers (name, code, kind,
  counts, row, last value); with `canEditRegisters`: "Zählwerk hinzufügen", edit, delete, "Aus Datenquelle
  übernehmen" (candidates dialog with checkboxes, `DEVICE` preselected). A hint when HT/NT registers exist and the
  total register also counts ("wird doppelt gezählt").
- **Reading page** (E8.1): a meter with registers shows one input per read register (label name + code, unit,
  expected value and range, last reading) in the entry panel; "Speichern" writes each filled register (one `POST` per
  register, warnings collected and confirmed together); the photo once per meter. Non-read registers listed below
  with their last value. The list shows the most urgent due state.
- **Exchange dialog** (E5): old and new reading per read register.
- **Rounds**: done marks follow `doneInRound`; overlap warning (R10) unchanged.
- **Review**: register name next to the meter name.

## Control Center

- Meter side panel (MeterPlugin): section "Zählwerke" with a table (name, code, kind, counts, row, last value) and
  add / edit (dialog: name, code, kind, row via the target selection dialog, counts, decimals, remarks) / delete /
  "Aus Datenquelle übernehmen" (same candidate rules via `MeterRegisters`, list with checkboxes).
- Meter exchange (`MeterFormReadingsTab`): old/new reading per read register. The CC no longer writes the samples
  itself: it sends the exchange to `POST /web/registers/meters/{id}/exchange` (via
  `JEVisDataSourceWS.postJsonAnswer`), so it behaves exactly as the web app (user decision 2026-12-09):
  plausibility warnings shown with "Trotzdem speichern" (resend with `confirm: true`), all registers or nothing,
  dependent rows reset, logged as `web:meter-exchange`. Errors (`400` messages, `403`) keep the dialog open.
- `DataObjectChain`/`ValueFormat`: a register row gets the register's "Decimal Places", else the meter's.

## Android app

Not changed in R05: it follows the "Online ID" and reads the main register. Register support comes with a later app
release (it can use `registers` of `GET /web/readings`).
