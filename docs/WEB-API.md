# Web API (JSON) for the web app

All endpoints are below `/JEWebService/v1`, need a Bearer access token (see `/auth/login`) and answer JSON with
`Cache-Control: no-store`. Rights are those of the logged-in user: objects without read right are never returned.

## Navigation (W1)

`GET /web/navigation` – organisations and buildings the user may read, each with its analyses and dashboards.
See `ResourceWebNavigation`.

## Analyses (W2)

### `GET /web/analyses/{id}` – configuration

```json
{
  "id": 1001,
  "name": "Electricity overview",
  "names": { "de": "Stromübersicht" },
  "chartsPerScreen": 2,
  "horizontalPies": 3,
  "horizontalTables": 3,
  "autoSize": true,
  "defaults": { "timeFrame": "TODAY", "aggregation": "NONE", "manipulation": "NONE" },
  "charts": [
    {
      "id": 0,
      "name": "Consumption",
      "type": "LINE",
      "minFractionDigits": 2,
      "maxFractionDigits": 2,
      "height": -1,
      "orientation": "HORIZONTAL",
      "fixYAxisToZero": false,
      "xAxisTitle": null,
      "yAxisTitle": null,
      "groupingInterval": 30.0,
      "colorMapping": "GREEN_YELLOW_RED",
      "rows": [
        {
          "key": "0-2001-Value",
          "objectId": 2001,
          "attribute": "Value",
          "name": "Meter A",
          "color": "#00538a",
          "axis": 0,
          "chartType": "DEFAULT",
          "unit": "kWh",
          "decimalDigits": -1,
          "calculation": false,
          "bubbleType": "NONE",
          "readable": true
        }
      ]
    }
  ]
}
```

- `type` of a chart and `chartType` of a row: `AREA, LOGICAL, LINE, BAR, COLUMN, BUBBLE, SCATTER, PIE, TABLE,
  HEAT_MAP, DEFAULT, TABLE_V, STACKED_AREA, STACKED_COLUMN, TABLE_H` (as `ChartType` of the Control Center). A row
  with `DEFAULT` uses the type of its chart.
- Chart type `REGRESSION` (web app only, 2026-11): multivariate linear regression (least squares with intercept) of
  one row on the others, computed in the browser from the row data of the answer. `bubbleType` gives the roles: `Y` =
  target (else the first row), `X` = drivers (else all other rows). Only timestamps at which every row has a value are
  used. The web shows the target and the model over time plus equation, R², adjusted R², RMSE, CV(RMSE) and per term
  coefficient, standard error, t and p. The Control Center reads the type as `LINE` until J25.
- `key` identifies a row within the analysis (used in the data answer).
- `bubbleType`: role of the row in a bubble chart, `X`, `Y`, `SIZE` or `NONE`. Without a row marked `X` the first
  row is the x row.
- `orientation`: for table charts, `HORIZONTAL` or `VERTICAL` (as in the Control Center).
- Numbers that are not finite (NaN, infinity) are written as `null`.
- An analysis that does not exist, is no analysis or may not be read by the user answers `404`.
- `readable: false`: the user may not read the data object of the row; the row has no name, unit or data
  (`name` is `null`), only the key.
- Both formats of stored analyses are read: the analysis file (attribute "Analysis File") and the older JSON in
  the attributes "Data Model" and "Charts".

### `POST /web/analyses/{id}/data` – data for a time frame

Request:

```json
{
  "timeFrame": "LAST_7_DAYS",
  "from": null,
  "to": null,
  "aggregation": "DAILY",
  "manipulation": "NONE",
  "timeZone": "Europe/Berlin"
}
```

- `timeFrame`: `TODAY, YESTERDAY, LAST_7_DAYS, THIS_WEEK, LAST_WEEK, LAST_30_DAYS, THIS_MONTH, LAST_MONTH,
  THIS_YEAR, LAST_YEAR, THE_YEAR_BEFORE_LAST` or `CUSTOM` with `from`/`to` (ISO 8601). Resolved like the
  Control Center (`AnalysisTimeFrame`), incl. the workday start/end of the analysis or user.
- `aggregation`: `AggregationPeriod` (`NONE, MINUTELY, QUARTER_HOURLY, HOURLY, DAILY, WEEKLY, MONTHLY, QUARTERLY,
  YEARLY, ...`), `manipulation`: `ManipulationMode` (`NONE, AVERAGE, SUM, MIN, MAX, MEDIAN, RUNNING_MEAN, ...`).
- `timeZone`: IANA time zone of the browser; used for the time frame and the aggregation (the Control Center uses
  the time zone of the computer). Unknown zones fall back to the time zone of the server.
- Unknown time frames fall back to `TODAY`, unknown aggregations and manipulations to `NONE`. `CUSTOM` without a
  valid `from`/`to` (or `to` before `from`) answers `400`.
- Calculated rows are aggregated in the time zone of the server (as the calculation service does).

Answer:

```json
{
  "from": "2026-08-31T00:00:00.000+02:00",
  "to": "2026-09-06T23:59:59.000+02:00",
  "charts": [
    {
      "id": 0,
      "rows": [
        {
          "key": "0-2001-Value",
          "status": "OK",
          "unit": "kWh",
          "samples": [[1788127200000, 120.5, null], [1788213600000, 80.25, "note"]],
          "stats": { "min": 80.25, "max": 120.5, "avg": 100.375, "sum": 200.75, "count": 2 }
        }
      ]
    }
  ]
}
```

- `from`/`to`: the resolved time frame; `to` is inclusive (the last full second of the workday, or now for
  time frames that include today).
- `status`: `OK`, `NO_DATA` (no samples in the time frame), `NO_PERMISSION`, `ERROR` (then `message`).
- `samples`: `[epoch milliseconds, value, note]`; `value` is a number, or a string for text data rows.
- `pieValue`: only for rows of pie charts, the value of the slice as in the Control Center (`PieChart`: samples
  without aggregation, summed for quantities, scaled to the sum unit for e.g. kW, else averaged). These rows have no
  `samples` (a year of 15-minute values would be several MB).
- `stats`: over the samples of the row, numbers only; `sum` only for quantities (like the Control Center's
  table below the chart), otherwise `null`. For calculated rows `avg` is the calculation over the whole time frame
  (like the Control Center), so it can lie outside min/max.
- Values are already converted to the unit of the row (unit prefix of the analysis), aggregated, manipulated
  and day-filtered exactly like in the Control Center (`ChartDataRow.getSamples`). Calculated rows are computed
  on the server (`CalcJobFactory`).

## Dashboards (W3)

View only. Widgets that write values in the Control Center (Value Editor, Toggle Switch, Slider, PlusMinus) are
delivered with their latest value and shown read-only.

### `GET /web/dashboards/{id}` – configuration

```json
{
  "id": 1002,
  "name": "Overview",
  "names": { "de": "Übersicht" },
  "width": 1863,
  "height": 886,
  "zoom": "FIT_WIDTH",
  "background": { "color": "#f4f4f4", "image": true, "mode": "DEFAULT" },
  "updateRate": 900,
  "timeFrame": "P1D",
  "timeFrames": [
    { "id": "P1D", "custom": false },
    { "id": "2005", "name": "Last 4 weeks", "custom": true }
  ],
  "widgets": [
    {
      "uuid": "7",
      "type": "Value",
      "x": 25, "y": 50, "width": 200, "height": 120, "layer": 0,
      "title": "Electricity", "tooltip": "",
      "style": {
        "background": "#ffffff", "fontColor": "#1a2a45", "fontSize": 13, "fontWeight": "BOLD", "italic": false,
        "underline": false, "titlePosition": "TOP_LEFT", "borderSize": 1, "borderColor": "#d0d4da",
        "cornerRadius": 4, "shadow": false
      },
      "decimals": 2, "decimalsAuto": false, "showValue": true,
      "timeFrame": null,
      "rows": [ { "key": "0-2001-Value", "objectId": 2001, "attribute": "Value", "name": "Meter A", "color": "#00538a",
                  "unit": "kWh", "decimalDigits": -1, "calculation": false, "readable": true } ],
      "chart": null,
      "config": { }
    }
  ]
}
```

- `zoom`: `FIT_WIDTH`, `FIT_HEIGHT`, `FIT_SCREEN` (stored as 98, 97, 99) or a number (factor, e.g. 1.0).
- `background.mode`: `DEFAULT` (top left, native size), `REPEAT`, `STRETCH`; the image comes from
  `GET /web/dashboards/{id}/background` (only if `image` is true).
- `timeFrame`: time frame of the dashboard ("Data Period"); `timeFrames`: the time frames a user can choose
  (`P1D, P1W, P1M, P1Y, P3Y, P5Y, P10Y, PT24H, P7D, P30D, P365D, PALL, CUSTOM` and the visible custom periods of
  the server sorted by name, `id` = object id, `name` = object name; `name` only for custom periods). A missing
  stored time frame becomes `P1D`; an unknown one is replaced by the data request (see below).
- Colors are CSS colors (`#rrggbb` or `rgba(r,g,b,a)`); Control Center colors `0xRRGGBBAA` are converted.
- `titlePosition`: JavaFX `Pos` names (`TOP_LEFT, TOP_CENTER, TOP_RIGHT, CENTER_LEFT, CENTER, CENTER_RIGHT,
  BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT`); legacy `left`/`right` become `CENTER_LEFT`/`CENTER_RIGHT` (as in the
  Control Center's `WidgetPojo`). `fontWeight`: JavaFX `FontWeight` names (`THIN` ... `NORMAL`, `BOLD` ... `BLACK`).
- `uuid` and all references to other widgets (`limit.source`, `percent.source`, `source` of `Time Frame`) are
  strings; "no source" is `null`. Widgets of old dashboards without uuid get the next free one.
- Widgets are sorted by `layer` (then their order in the file); a higher layer is drawn on top.
- `timeFrame` of a widget: its own fixed time frame (`forcedInterval` of the data handler, e.g. `LASTVALUE`,
  `P1M`), otherwise `null` (the dashboard's).
- `rows`: data rows of the widget, same fields and rules as the rows of an analysis (unreadable rows have
  `readable: false` and no name or unit). Except for `Chart` widgets, `decimalDigits` is the effective number of
  decimal places like `Widget.getDecimals` of the Control Center: the row's own setting if set, else (with
  `decimalsAuto`) those of the data object (`ValueFormat`: data object or its measuring instrument, default 2),
  else the widget's `decimals`; `-1` only for unreadable rows.
- `chart`: only for `Chart` widgets: one chart like `charts[0]` of `GET /web/analyses/{id}` (type, axes, rows).
- `type` and `config` (type specific, normalised):

| `type` | `config` |
|---|---|
| `Title` | `{}` (text = `title`) |
| `Value` | `{ "limit": { "source": uuid\|null, "upper": {"enabled", "value", "color", "offset"}, "lower": {…} }\|null, "percent": { "source": uuid, "diff": bool, "minFractionDigits", "maxFractionDigits" }\|null, "dimIncompletePeriod": bool }` |
| `String Value` | `{}` |
| `Table`, `Pie`, `Chart` | `{}` |
| `Gauge` | `{ "minimum", "maximum", "inPercent", "showTitle", "showUnit", "showValue", "sections": [{"start","end","color"}] }` |
| `LinearGauge` | `{ "minimum", "maximum", "inPercent", "color", "borderColor", "majorTickStep", "showTitle", "showUnit", "showValue" }` |
| `Battery` | `{ "minimum", "maximum", "color", "showValue" }` |
| `Shape` | `{ "shape": "RECTANGLE"\|"ELLIPSE", "minColor", "maxColor", "minValue", "maxValue" }` |
| `Arrow` | `{ "orientation": "LEFT_RIGHT"\|"RIGHT_LEFT"\|"TOP_BOTTOM"\|"BOTTOM_TOP", "shape": "ARROW"\|"LINE" }` |
| `NetGraph` | `{ "minimum": 0, "maximum", "inPercent", "rows": [{"key", "minimum", "maximum"}] }` (`maximum` = the stored global maximum, default 35; the Control Center stores min/max per data row, used with `inPercent`) |
| `Sankey` | `{ "showValue", "showPercent", "nodes": [{"key", "children": [key]}] }` (keys of `rows`) |
| `Time Frame` | `{ "source": uuid\|null, "start": "PERIOD_FROM"\|"NONE", "end": "PERIOD_UNTIL"\|"LAST_TS"\|"NONE", "format": pattern, "count": bool }` |
| `Alarm Count` | `{ "objectId": id\|null }` |
| `Image` | `{ "objectId": id\|null, "link": link\|null }` (image from `GET /web/objects/{objectId}/image`; `link` has the same shape as for the link widgets) |
| `Analyse-Link`, `Dashboard-Link`, `Report-Link` | `{ "link": { "kind": "ANALYSIS"\|"DASHBOARD"\|"REPORT", "id": id, "timeFrame": id\|null, "readable": bool } }` |
| `Slider` | `{ "minimum", "maximum" }` (as far as set), shown read-only |
| `PlusMinus` | `{ "increment" }` (as far as set), shown read-only |
| `Value Editor`, `Toggle Switch` | `{}`, shown read-only |

Unknown widget types are delivered with their `type` and an empty `config` and are shown as an empty frame.

### `POST /web/dashboards/{id}/data` – values for a time frame

Request:

```json
{ "timeFrame": "P1W", "date": "2026-11-06T12:00:00+01:00", "from": null, "to": null, "timeZone": "Europe/Berlin" }
```

- `timeFrame`: one of `timeFrames` (custom periods by id), also `LASTVALUE`; `CUSTOM` needs `from`/`to` (else
  `400`). Unknown time frames fall back to the dashboard's, then to `P1D`; the answer's `timeFrame` is the one used.
- `date`: reference time of the period (the period containing it, or ending at it for the rolling ones);
  `null` = now; dates in the future count as now; an invalid date answers `400`. The answer contains
  `previous`/`next` reference times for the arrows of the time frame bar: the date moved by the length of the time
  frame (`P3Y`: 3 years, `PT24H`: 24 hours, custom periods: the length of their interval); `next` is `null` if the
  current period already contains now (a later `next` is moved back to now). Both are `null` for `CUSTOM` (the front
  end moves the period by its own length), `PALL`, `LASTVALUE` and custom periods ending "now".
- `timeZone`: as for analyses.

Answer:

```json
{
  "timeFrame": "P1W",
  "from": "2026-11-02T00:00:00.000+01:00", "to": "2026-11-08T23:59:59.999+01:00",
  "previous": "2026-10-30T12:00:00.000+01:00", "next": null,
  "widgets": {
    "7": {
      "from": "2026-11-02T00:00:00.000+01:00", "to": "2026-11-08T23:59:59.999+01:00",
      "rows": [ { "key": "0-2001-Value", "status": "OK", "message": null, "unit": "kWh", "value": 1234.5,
                  "lastTimestamp": "…", "count": 672 } ]
    },
    "12": { "from": "…", "to": "…", "rows": [ { "key": "…", "status": "OK", "unit": "kW", "samples": [[…]], "stats": {…},
                                              "lastTimestamp": "…", "count": 168 } ] },
    "15": { "from": "…", "to": "…", "alarmCount": 3 },
    "16": { "from": "…", "to": "…", "rows": [ { "key": "…", "status": "OK", "text": "open", "lastTimestamp": "…", "count": 3 } ] }
  }
}
```

- Only widgets with data are listed (no `Title`, `Image`, `Arrow`, link and unknown widgets, no widgets without
  rows). Per widget: the resolved interval (`from`/`to`, its own fixed time frame if it has one; a fixed time frame
  of zero length, `LASTVALUE` or `PALL`, keeps the dashboard interval like the Control Center) and per row `status`
  (`OK, NO_DATA, NO_PERMISSION, ERROR`, as for analyses) and `message`.
- Rows are evaluated like `DataModelDataHandler`: with the aggregation/manipulation stored with the row (older
  dashboard files), no aggregation if the automatic aggregation of the interval (see below) is finer than the period
  of the row, rows aggregated daily or coarser are read for whole days; `LASTVALUE` reads each row at its last
  sample, `PALL` from its first to its last sample (also when `PALL` is the dashboard's time frame, where the Control
  Center would load nothing), and with a fixed `LASTVALUE`/`PALL` only the newest sample is kept.
- `value` (all data widgets except `Chart` and `String Value`): one value for the interval, like the Control
  Center's widgets (absolute mode of `ChartDataRow`: sum for quantities, the calculation over the interval for
  calculated rows, the manipulation result otherwise); `LASTVALUE` = the newest sample. `lastTimestamp`: time of
  the newest sample in the interval (`Time Frame` widgets: the latest sample of the attribute, as the Control
  Center shows it). `count`: number of samples in the interval (before they are reduced to one value).
- `Chart` widgets get `samples`/`stats` like the rows of an analysis, with the Control Center's automatic
  aggregation (rows without own aggregation: under 6 days none, under 27 days hourly, under 364 days daily,
  otherwise weekly; not for heat maps and not for rows with a rate unit such as kW), plus `lastTimestamp` and
  `count`.
- `String Value`: `text` = newest sample in the interval (for a numeric row its absolute value as text).
- Input widgets (`Value Editor`, `Toggle Switch`, `Slider`, `PlusMinus`): `value` (or `text` if not numeric) and
  `lastTimestamp` of the latest sample of the attribute, independent of the time frame (the Control Center's
  `forceLastValue`), not converted; `unit` = display unit of the attribute; no `count`.
- `Alarm Count`: `alarmCount` = number of alarms in the dashboard interval (JSON alarm logs of the enabled alarm
  configurations at or below `objectId`, all if `null`); no `rows`.
- Percent and limit colors (references to other widgets) are computed in the browser from these values.

### `GET /web/dashboards/{id}/background`, `GET /web/objects/{id}/image`

The background image of the dashboard (attribute "Background") and the image of an Image widget (latest sample of
the attribute "File", otherwise of the first file attribute holding an image), with its content type; 404 if there
is none, it is no image (PNG, JPEG, GIF, BMP, WebP, SVG, recognised by content) or the user may not read the object.
`Cache-Control: private, max-age=300`, `X-Content-Type-Options: nosniff`; SVG additionally with a restrictive
`Content-Security-Policy`.

### Start dashboard

`GET /web/navigation` additionally answers `"startDashboard": id|null`: the user's attribute "Start dashboard"
if the user may read it (for a Dashboard Collection: the first readable dashboard of its attribute "Dashboards").

### Time frames of dashboards

As the Control Center's `TimeFrameFactory`, in the time zone of the request: `P1D` the day (no workday), `P1W`
Monday to Sunday, `P1M`, `P1Y`, `P3Y`/`P5Y`/`P10Y` the last 3/5/10 full years (the Control Center's `P10Y` covers
only 5 years, fixed here), all except `P1D` with the workday of the dashboard's building (a workday over midnight
starts the day before); `PT24H`, `P7D`, `P30D`, `P365D` end at the reference date; custom periods are resolved by
`DateHelper` (for a widget with "fixed time frame": for now instead of the reference date).

## Appointments and maintenance (W4.1)

View only. Entries are objects of class "Appointment" / "Maintenance Message" (JSON in their attribute "Data",
see `org.jevis.commons.appointment.Appointment` and `org.jevis.commons.maintenance.MaintenanceEntry`) in
"Appointment Directory" / "Maintenance Directory" folders. Only entries the user may read are returned.

### `GET /web/appointments`

```json
{
  "today": "2026-11-06",
  "appointments": [
    {
      "id": 3001, "name": "Calibration main meter",
      "site": { "id": 1001, "name": "Plant", "names": {} },
      "directory": { "id": 3000, "name": "Appointments" },
      "title": "Calibration main meter", "description": "…",
      "due": "2026-11-02T09:00", "nextDue": "2027-11-02T09:00",
      "recurrence": "YEARLY", "anchorDay": 2, "reminderDays": 3, "reminderDay": "2026-10-30",
      "status": "OPEN", "overdue": true, "dueSoon": false, "lastDone": null,
      "linkedObject": { "id": 2001, "name": "Main meter", "readable": true },
      "recipients": { "count": 2, "names": ["Energy team"] },
      "lastMail": "2026-10-31T00:33:51",
      "created": "2026-10-31T00:31:49", "createdBy": "Admin"
    }
  ]
}
```

- Times are local date-times of the server (`yyyy-MM-ddTHH:mm`) as stored in the entries; `today` is the server's
  date used for `overdue`/`dueSoon` (`AppointmentLogic.isOverdue`/`isDueSoon`).
- `site`: nearest readable organisation or building above the entry (as in the navigation), `null` if none.
- `directory`: the folder the entry lies in, `null` if the user may not read it.
- Order: by `due` (entries without due date last), then title.
- `recurrence`: `NONE, MONTHLY, QUARTERLY, YEARLY` (`Appointment.Recurrence`);
  `nextDue`: the due date after this one for recurring entries (`AppointmentLogic.nextDue`), else `null`.
- `linkedObject`: `null` if none; without read right only `{ "id", "readable": false }`.
- `recipients.names`: names of the recipients (users/groups) the user may read; `count` = all recipients.
- `lastMail`: from the attribute "Mail State" (`MailState`), `null` if none.
- Entries whose JSON cannot be read are listed with `title` = object name and `status: null` (all other entry
  fields `null`, `overdue`/`dueSoon`/`active` `false`; also for maintenance).

### `GET /web/maintenance`

```json
{
  "now": "2026-11-06T10:15",
  "entries": [
    {
      "id": 3101, "name": "Server update",
      "site": null, "directory": { "id": 3100, "name": "Maintenance" },
      "type": "MAINTENANCE", "title": "Server update", "description": "…", "impact": "…",
      "start": "2026-11-06T18:00", "end": "2026-11-06T18:30", "durationMinutes": 30,
      "status": "PLANNED", "active": true,
      "recipients": { "count": 1, "names": [] },
      "informRequested": "2026-10-31T00:32:52", "doneAt": null, "lastMail": "…",
      "created": "…", "createdBy": "Admin"
    }
  ]
}
```

- `type`: `MAINTENANCE` or `KNOWN_ISSUE`; `status`: `PLANNED, IN_PROGRESS, DONE`; `end` = `start` + duration
  (`null` without duration); `active` = status `PLANNED` or `IN_PROGRESS` (shown as banner in the web app).
- `site`, `directory`, `recipients`, `lastMail` as for appointments. Order: by `start` descending (newest first,
  entries without start last), then title.

### Navigation

`GET /web/navigation` additionally answers `"modules": { "appointments": n, "maintenance": n }` (number of readable
entries) so the menu only shows modules with entries.

## Action plans, nonconformities, legal register (W4.2)

View only. A plan object ("Action Plan v2", "NonconformityPlan", "Index of Legal Provisions") holds the plan
settings; its items ("Action", "Nonconformity", "Obligation") keep their content as JSON in the file attribute
"Data" (latest sample, written by the Control Center with Gson; keys with spaces, legacy spellings like
`Desciption`, `EnpI`, `No`/`Nr`). Items marked `"Deleted": true` are not returned. Only plans and items the
user may read are returned. Dates are ISO 8601 with offset as stored (`null` if not set).

### `GET /web/actionplans`

```json
{
  "today": "2026-11-06",
  "plans": [
    {
      "id": 4001, "name": "Action plan", "site": { "id": 1001, "name": "Plant", "names": {} },
      "prefix": "AP", "statuses": ["Offen", "Erledigt"], "fields": ["Produktion"], "seus": ["Lighting"],
      "media": [ { "id": "Strom", "name": "Strom", "co2": 0.366 } ],
      "actions": [
        {
          "id": 4101, "no": 3, "number": "AP 003",
          "title": "…", "description": "…", "note": "…", "fromUser": "…", "responsible": "…", "distributor": "…",
          "createDate": "…", "plannedDate": "…", "doneDate": "…",
          "status": "Offen", "field": "Produktion", "medium": "Strom", "mediumName": "Strom", "seu": "",
          "correction": "…", "followAction": "…", "alternativeMeasures": "…",
          "affectedProcessNote": "…", "energyFlowNote": "…", "evaluationNote": "…",
          "npv": { "interestRate": 10.0, "investment": 1000.0, "saving": 300.0, "runningCost": 0.0, "inflation": 3.1,
                   "years": 5, "duration": 3, "result": 123.4, "profitabilityIndex": 1.12, "resultOverX": 1.0,
                   "profitabilityIndexOverX": 1.0, "sumDeposits": 1500.0, "sumPayouts": 1000.0, "sumNet": 500.0,
                   "yearRows": [ { "year": 1, "deposit": 309.3, "cost": 0.0, "net": 309.3, "discounted": 281.2 } ] },
          "consumption": { "before": 100.0, "after": 80.0, "diff": 20.0, "unit": "kWh", "objectId": 2001,
                           "beforeFrom": "…", "beforeUntil": "…", "afterFrom": "…", "afterUntil": "…" },
          "enpi": { "…": "same fields as consumption" },
          "checkList": { "processDocument": false, "…": "booleans as stored, plus newEnPI (text)" },
          "daysSinceDone": 120, "savingsSinceDone": 6.58, "attachments": 1
        }
      ]
    }
  ]
}
```

- `number` = `prefix` + no (3 digits) like the Control Center; `mediumName` = name of the medium id in `media`
  (old plans with a `;` list: name = id, CO₂ factor 0.4).
- `npv`: the stored inputs; `yearRows` and all results are computed from them like `NPVData.updateResults`
  (`deposit = saving·(1+inflation)^y`, `cost = runningCost·(1+inflation)^y`, `net`, `discounted = net/(1+rate)^y`;
  `result = -investment + Σ discounted`, `…OverX` over the first `duration` years, `sumDeposits` = Σ deposit,
  `sumPayouts` = investment + Σ cost, `sumNet`). The results stored in the file are not used: the Control Center only
  recomputes them when an input is edited, so they can be outdated. (The stored keys "Sum Investment"/"Sum Payout"
  hold the deposits/payouts.)
- `consumption`/`enpi`: stored values (not recomputed); `unit` from the data object (attribute `Unit` or the display
  unit of `Value`), `null` if not readable; `null` if not set.
- `daysSinceDone` (from `doneDate` to `today`, `null` without done date), `savingsSinceDone` =
  `daysSinceDone · consumption.diff / 365` like the Control Center. The figures above the list (sums, gross,
  per medium, CO₂ = `co2 · kWh / 1000`, savings since a date, count per status) are computed in the browser from
  the filtered actions.
- `attachments`: number of readable attachments (see below).

- `statuses`: the plan's "Custom Status" list plus every status used by its actions (the Control Center also adds
  its translated "done" status; the server does not know the language). `mediumName` falls back to the stored
  medium value if the id is not in `media`. Numbers that are NaN/Infinity are `null`; `npv`, `consumption`,
  `enpi` are `null` if not stored.
- `checkList` keys: `processDocument, workInstruction, testInstruction, drawing, other, additionalAction,
  affectsOthers, consumptionDocumented, targetReached, documentCorrectionText, documentCorrection, additionalMeter`
  (booleans) and `newEnPI` (text).
- Items whose "Data" file is missing or unreadable are left out (as in the Control Center), as are plans, items and
  files in the recycle bin.

### `GET /web/nonconformities`

```json
{
  "plans": [
    {
      "id": 4201, "name": "Nonconformities", "site": null, "prefix": "NC",
      "media": ["Strom", "Gas"], "fields": ["…"], "seus": ["…"],
      "items": [
        {
          "id": 4301, "nr": 1, "number": "NC 001", "title": "…", "creator": "…", "responsible": "…",
          "description": "…", "cause": "…", "immediateMeasures": "…", "correctiveActions": "…", "action": "…",
          "medium": "Strom", "fields": ["…"], "seu": "…",
          "createDate": "…", "plannedDate": "…", "doneDate": null, "open": true, "overdue": false,
          "checkList": { "immediateActionRequired": true, "…": "booleans as stored" },
          "warnings": ["IMMEDIATE_MEASURES_MISSING"], "attachments": 0
        }
      ]
    }
  ]
}
```

- `open` = no done date; `overdue` = open and planned date before today.
- `warnings` (checks of the Control Center): `IMMEDIATE_MEASURES_MISSING` (immediate action required but no
  measures), `DONE_WITHOUT_ACTION`, `DONE_IN_FUTURE`.

- `number`: prefix + number with 3 digits (the Control Center shows the number without padding).
- `checkList` keys: `immediateActionRequired, effectOnOngoingProcesses, routinelyAffected, employeeTrained,
  documentsChangesNeeded, processInstructions, workInstructions, testInstructions, design, model, miscellaneous,
  metrics`. `warnings` lists every check that applies (the Control Center shows the first one).

### `GET /web/legal`

```json
{
  "plans": [
    {
      "id": 4401, "name": "Legal register", "site": null, "categories": ["…"], "scopes": ["…"],
      "obligations": [
        {
          "id": 4501, "uuid": "…", "nr": 72, "title": "…", "designation": "…", "description": "…",
          "importance": "…", "link": "https://…", "category": "…", "scope": "…", "relevant": true,
          "issueDate": "…", "currentVersionDate": "…", "examinationDate": "…", "attachments": 0
        }
      ]
    }
  ]
}
```

- `link` only if it is an `http(s)` URL, otherwise `null`.

### Attachments

- `GET /web/objects/{id}/attachments` → `[{ "id": 4601, "name": "offer.pdf", "size": 12345, "date": "…" }]`: the
  "File" child objects of a readable item (latest sample of their attribute "File").
- Only for items of class Action, Nonconformity or Obligation (others: 404); `size` is `null` if the stored file is
  missing; `date` is the sample time (ISO 8601). Tag values of old plans may be `;` lists (e.g. `field`), the web
  app matches each part.
- `GET /web/files/{id}` → the file (content type from the name, `Content-Disposition: attachment`,
  `X-Content-Type-Options: nosniff`, `Cache-Control: private, no-store`); 404 if missing or not readable.

### Navigation

`modules` additionally holds `actionPlans`, `nonconformities` and `legal` (number of readable plans).

## Meters, base data, equipment (W4.3)

View only. Tables over the native attributes of the objects, like the Control Center's plugins "Meter Plugin",
"Base Data Plugin" and "Equipment Plugin". Only objects the user may read are returned.

### `GET /web/registers/{kind}?lang=de`

`kind`: `meters`, `basedata`, `equipment`. `lang`: language of class and column names (from `var/i18n`, fallback
English, then the technical name).

```json
{
  "kind": "meters",
  "today": "2026-11-11",
  "groups": [
    {
      "key": "5001", "name": "Plant", "site": { "id": 1001, "name": "Plant", "names": {} },
      "columns": [
        { "key": "Serial Number", "name": "Seriennummer", "type": "TEXT", "unit": null, "position": 12, "visible": true }
      ],
      "rows": [
        {
          "id": 5101, "name": "Main meter", "className": "Electricity Measurement Instrument",
          "classLabel": "Stromzähler", "path": "Plant / Meters", "medium": "ELECTRICITY",
          "values": { "Serial Number": "A-123", "Installation Date": "2015-10-01", "Picture": { "file": "meter.jpg", "image": true } },
          "target": { "id": 2001, "attribute": "Value", "name": "Main meter data", "readable": true },
          "last": { "value": 12345.6, "unit": "kWh", "timestamp": "2026-11-10T23:45:00.000+01:00", "decimals": 1 },
          "verification": { "due": "2026-12-31", "overdue": false }
        }
      ]
    }
  ]
}
```

- `groups` (tabs as in the Control Center):
  - meters: one per "Measurement Directory" (`name` = its building, else the directory name);
  - basedata: one per parent folder of the "Base Data" objects (`name` = folder name, with `site`);
  - equipment: one per equipment class ("Building Equipment" and subclasses; `name` = translated class name).
- `columns`: meters: union of the attribute types of the meters in the group; equipment: the types of the class;
  basedata: none (fixed columns name, path, last value, timestamp). Sorted by GUI position. `type`: `TEXT, NUMBER,
  INTEGER, BOOLEAN, DATE, DATETIME, FILE, TARGET, TEXTAREA`; `unit` for numbers with unit; `visible`: shown by
  default (meters: the Control Center's default list; equipment: all).
- `values`: latest sample per attribute key, typed (number, boolean, string, date `yyyy-MM-dd`); file attributes as
  `{ "file": name, "image": bool }` (download below; `image` from the file name); targets as `{ "id", "attribute",
  "name", "readable" }`; passwords never; missing or empty values are absent (the key is left out). `values` holds
  every attribute of the row's class (all columns of the group, not only the visible ones), e.g. `Type`, `Location`.
  Dates are given as `yyyy-MM-dd` (also for `DATETIME`); values that cannot be converted are given as text.
- meters:
  - `medium`: `ELECTRICITY, GAS, WATER, HEAT, AIR, COMPRESSED_AIR, NITROGEN` (the classes "Electricity/Gas/Water/
    Heat/Air/Compressed-Air/Nitrogen Measurement Instrument" and their subclasses, like the Control Center's
    `MediumColumn`), `null` for all other meter classes;
  - `target`: the "Online ID" (`id:Attribute`, first target), `null` if not set; name only if readable;
  - `last`: latest sample of the target (value, display unit, timestamp, decimals = "Decimal Places" of the meter,
    else of the target), `null` if none or not readable;
  - `verification`: always an object for meters (absent for base data and equipment); `due`: attribute
    "Verification Date" (next due date), `null` if not set; `overdue` = due before `today` (`false` without date).
  - Groups: also directories without meters; rows sorted by name; meters below meters and in subfolders are part of
    the group of the directory (only through objects the user may read).
- basedata: `last` = `{ "value", "unit", "timestamp", "period" }`: latest sample of "Value" with display unit;
  `period` = attribute "Period" of the object (ISO period, e.g. `P1M` → format the timestamp as month like the
  Control Center), `null` if not set; `last` is `null` without sample.
- equipment: `site` of the groups is `null` (a class spans several sites; see `path` of the rows).

### `GET /web/registers/objects/{id}/history?limit=12`

The last samples (newest first) of a base data object's "Value", or of a meter's target (its "Online ID"; attribute
`Value` if the Online ID names an object only). `{ "unit": "kWh", "samples": [ { "timestamp": "…", "value": 12345.6,
"note": "Meter Tausch" } ] }`. `limit`: default 12, at most 100. A meter without Online ID answers `{ "unit": null,
"samples": [] }`; 404 if the object (or the meter's target) is not readable or is no meter/base data object.

### `GET /web/registers/objects/{id}/files/{attribute}`

The latest file of a file attribute (picture, datasheet, verification documentation) of a readable object.
`{attribute}` is the attribute name, URL-encoded (`Verification%20Documentation`), matched without case; only file
attributes of readable meters, base data and equipment objects (others: 404). `?inline=true` only for PNG, JPEG,
GIF, WebP and BMP detected from the bytes (content type image/*, `Content-Disposition: inline`); everything else
(also SVG) as attachment; nosniff, `Cache-Control: private, no-store`.

### `GET /web/registers/meters/{id}/qr.svg`

The meter's QR code as SVG, same text as the Control Center's labels (`MeterQrCode.payload`: meter id, Online ID
target, server). The server address is taken from the request (`X-Forwarded-Proto`/`X-Forwarded-Host` behind a
proxy, else the request URL), e.g. `https://sunandcharge.app:443`. The target is only part of the code if the
user may read it. `Cache-Control: private, max-age=300`; 404 if the meter is not readable.

### Navigation

`modules` additionally holds `meters`, `basedata`, `equipment` (number of readable objects of the meter classes,
"Base Data", equipment classes; not in the recycle bin).

## Notes (W4.4)

View only, like the Control Center's "Notes Plugin". A note is one timestamp of a "Data Notes" object (a child of a
data row): sample of `Value` (text) plus the samples of `Tag` and `User` at the same timestamp. Only notes of
"Data Notes" objects the user may read (and that are not in the recycle bin) are returned.

### `GET /web/notes?from=2026-08-11&to=2026-11-11&timeZone=Europe/Berlin&lang=de`

- `from`/`to`: days (`yyyy-MM-dd`, both inclusive) in `timeZone` (IANA, fallback: time zone of the server).
  Default: the last 3 months up to today. `to` before `from` or more than 3 years answers `400`.
- `lang`: language of the tag names (fallback English).

```json
{
  "from": "2026-08-11T00:00:00.000+02:00",
  "to": "2026-11-11T23:59:59.999+01:00",
  "tags": [ { "id": "4", "name": "Ereignis" } ],
  "notes": [
    {
      "id": "23685-1793700900000",
      "timestamp": "2026-11-03T09:15:00.000+01:00",
      "text": "Lastspitze durch Anlauf Kompressor 2",
      "tags": ["4"],
      "user": "Demo",
      "notesObject": 23685,
      "row": { "id": 23672, "name": "Strom - Gesamt", "className": "Data", "path": "Daten / Strom", "readable": true },
      "site": { "id": 23053, "name": "Musterwerk" }
    }
  ],
  "truncated": false
}
```

- `notes`: newest first, at most 5000 (`truncated: true` if there are more in the time frame).
- `id`: `<notesObject>-<epoch milliseconds>`, unique per note.
- `tags`: the tag ids of the note. The `Tag` sample holds a `;`-separated list of tag ids (`0`–`13`) or, in old
  notes, tag names in any language; both are mapped to the ids like the Control Center's `NoteTag.parseTags`.
  Unknown texts are kept as their own id (the text itself) and listed in `tags` of the answer with `name` = text.
- top-level `tags`: all tags used in the answer plus the 14 standard tags (`0` none, `1` audit, `2` task,
  `3` report, `4` event, `5` reminder, `6` error, `7` question, `8` service, `9` characteristic, `10` comment,
  `11` measure, `12` disturbance, `13` maintenance, as the Control Center's `NoteTag`),
  names translated (`plugin.notes.tags.*`).
- `user`: sample of `User` at the timestamp, `null` if none. `text`: `""` if the `Value` sample is empty.
- `row`: the parent of the "Data Notes" object (the data row); `name`, `className` and `path` only if readable
  (`readable: false` otherwise, then the note is still returned). `path`: names below the building (not included,
  see `site`) down to the parent of the row, separated by ` / `, up to the first parent the user may not read;
  `null` if empty.
- `site`: the next readable "Building" (or subclass) above the row (`{ "id", "name" }`), `null` if there is none.

### `GET /web/rows/{id}/samples?from=…&to=…`

Raw samples of the `Value` attribute of a readable data row (any class with a `Value` attribute: Data, Clean Data,
Math Data, ...), for the curve around a note. `from`/`to`: ISO 8601 date-times, at most 31 days (plus one hour for the switch to winter time) apart, else `400`.

```json
{ "unit": "kWh", "samples": [[1793696400000, 12.5], [1793697300000, 13.1]], "truncated": false }
```

- `samples`: `[epoch milliseconds, value]`, oldest first, values in the display unit (like the analysis), at most
  5000 (`truncated`). Text rows: value as string. 404 if the row is not readable or has no `Value` attribute.

### Notes in analyses

`POST /web/analyses/{id}/data`: every row (not the pie rows) additionally has `notes`, the notes within the
resolved time frame of the "Data Notes" objects below the row's object and — if the row is a Clean Data row — below
its raw data parent, if the user may read them: `[{ "timestamp": epoch milliseconds, "text": "…", "tags": ["4"],
"user": "Demo" }]` (oldest first, at most 200 per row; `[]` if none). The web app shows them as markers on the
curve (tooltip with text, tags, user).

### Navigation

`modules` additionally holds `notes`: number of readable "Data Notes" objects (not in the recycle bin).

## Alarms (W4.5)

View only, like the Control Center's "Alarm Plugin" (`plugin/alarms/AlarmPlugin`, `AlarmRow`); alarms are
confirmed in the Control Center. JEAlarm writes the alarms it finds as JSON files (`JsonAlarm[]`) into the attribute
`Log File` of an "Alarm Configuration"; one file sample per run. An alarm is one entry of such a file. Only
configurations the user may read, that are enabled (`Enabled`) and not in the recycle bin count.

### `GET /web/alarms?from=2026-11-04&to=2026-11-11&state=open&timeZone=Europe/Berlin&lang=de`

- `from`/`to`: days (`yyyy-MM-dd`, both inclusive) in `timeZone`. Default: the last 7 days up to today. `to` before
  `from` or more than 1 year answers `400`, as does an unknown `state`. Like the Control Center, the time frame selects the **log file samples**
  (when JEAlarm logged the alarms); every alarm of a selected file is returned, also if its own timestamp is older.
- `state`: `open` (default; lines not acknowledged by every configuration that reported them), `checked` or `all`.
  Acknowledgement is per alarm (docs/ALARMS-OUTAGE.md "Acknowledgement per alarm", attribute `Alarm Acknowledgements`).
- `lang`: language of the type and log value names (fallback English).

```json
{
  "from": "2026-11-04T00:00:00.000+01:00",
  "to": "2026-11-11T23:59:59.999+01:00",
  "state": "open",
  "alarms": [
    {
      "id": "23673|Value|1793700900000|L1",
      "timestamp": "2026-11-10T14:15:00.000+01:00",
      "logged": "2026-11-10T23:43:00.000+01:00",
      "checked": false,
      "canConfirm": true,
      "configurations": [
        { "id": 24202, "name": "Strom - Gesamt - Bereinigte Daten", "checked": false, "checkedBy": null, "checkedAt": null, "canConfirm": true }
      ],
      "row": { "id": 23673, "name": "Strom - Gesamt - Bereinigte Daten", "className": "Clean Data", "path": "Daten / Strom / Strom - Gesamt", "readable": true },
      "site": { "id": 23053, "name": "Musterwerk" },
      "attribute": "Value",
      "isValue": 812.5,
      "operator": ">",
      "shouldBeValue": 700.0,
      "tolerance": 5.0,
      "unit": "kWh",
      "type": "L1",
      "typeName": "Grenzwert Stufe 1",
      "logValue": 1,
      "logValueName": "Normaler Alarm"
    }
  ],
  "truncated": false
}
```

- `alarms`: newest `timestamp` first, at most 5000 (`truncated: true` if there are more).
- One entry per alarm line: log entries of all configurations with the same row, attribute, timestamp and type are
  merged. `id`: the alarm key `<object>|<attribute>|<epoch milliseconds>|<type>`.
- `logged`: timestamp of the earliest log file sample holding the alarm.
- `configurations`: the configurations that reported the alarm (by name), each with its state for this alarm:
  `checked`, `checkedBy` (account from the note "Checked by <account>", other notes unchanged, `null` without note),
  `checkedAt` (time of the acknowledging sample) and `canConfirm` (write or execute right). `checked` of the line:
  every configuration acknowledged it; `canConfirm` of the line: at least one configuration can be confirmed.
- `row`: the object of the alarm (`JsonAlarm.object`), same shape and rules as the notes' `row` (`name`,
  `className`, `path` only if readable). `site`: next readable building above the row, else above the
  configuration, else `null`.
- `isValue`, `shouldBeValue`, `tolerance`: as logged (`null` if missing). `unit`: display unit of the alarm's
  attribute (as `ResourceWebRegisters.unitLabel`), `""` if none or the row is not readable.
- `operator`: as logged, normalised like the Control Center's operator column: `>`, `≥` (also for `>=` and `""`),
  `=`, `≠` (`!=`), `<`, `≤` (`<=`); other texts unchanged.
- `type`: `AlarmType` (`L1, L2, D1, D2, DYNAMIC, STATIC, GAP, NONE`); `typeName` translated like
  `Alarm.getTranslatedTypeName` (`plugin.alarm.table.translation.*`).
- `logValue`: `0` system, `1` normal, `2` standby, `4` silent; `logValueName` translated like `AlarmPlugin.getAlarm`
  (`plugin.alarm.table.alarm.*`).
- Unlike the Control Center, an alarm is listed even if its row no longer has a sample at the alarm's timestamp.

### Row history

The web app shows the curve of the alarm's row one day before and after the alarm with `GET /web/rows/{id}/samples`
(see Notes), with the limit (`shouldBeValue`) as a line if present.

### Navigation

`modules` additionally holds `alarms`: number of readable, enabled "Alarm Configuration" objects, and
`alarmsOpen`: number of open alarm lines in the log file samples of the last 7 days (the menu badge).

## Reports (W4.6)

View only, like the Control Center's "Report Plugin" (`plugin/reports/ReportPlugin`): the reports' generated files
can be viewed and downloaded; reports are configured and run in the Control Center / by JEReport. A report is an
object of class "Report" or a subclass ("Periodic Report") that the user may read and that is not in the recycle
bin. JEReport writes one file sample per run into `Last Report PDF` (PDF) and `Last Report` (XLSX); an XLSX belongs
to the PDF written within one minute of it (as `ReportPlugin.loadReport`).

### `GET /web/reports`

```json
{
  "reports": [
    {
      "id": 23801,
      "name": "Monatsbericht Energie",
      "className": "Periodic Report",
      "path": "Berichte",
      "site": { "id": 23053, "name": "Musterwerk" },
      "enabled": true,
      "schedule": "MONTHLY",
      "latest": { "timestamp": "2026-11-01T06:00:12.000+01:00", "pdf": true, "xlsx": true, "docx": false, "name": "Monatsbericht Energie_202610.pdf" },
      "count": 24
    }
  ]
}
```

- `reports`: sorted by site name (reports without site last), then path (without path first), then name
  (case-insensitive, locale-aware), like the Control Center. Time stamps are in the server's time zone.
- `path`: names below the building/organisation down to the parent of the report (same rules as the notes'
  `row.path`), `null` if empty. `site`: next readable building above the report, else `null`.
- `enabled`: latest `Enabled` sample is true. `schedule`: latest `Schedule` sample as stored (`null` if none or not a
  periodic report).
- `latest`: newest PDF output (`timestamp` of its sample, `name` = file name, `xlsx` / `docx` = an XLSX / Word output within one minute
  exists), `null` if the report has no PDF output yet (the Control Center shows such reports disabled).
- `count`: number of PDF outputs.

### `GET /web/reports/{id}/files`

All outputs of a readable report, newest first:

```json
{
  "id": 23801,
  "name": "Monatsbericht Energie",
  "files": [
    { "timestamp": "2026-11-01T06:00:12.000+01:00", "name": "Monatsbericht Energie_202610.pdf", "xlsx": "2026-11-01T06:00:11.000+01:00", "docx": null }
  ]
}
```

- `timestamp`: of the PDF sample; `xlsx` / `docx`: timestamp of the matching XLSX / "Last Report DOCX" sample within
  one minute (`null` if none; DOCX only for reports with a Word template, see docs/REPORTS-ENMS.md "Word template"). 404 if the report
  is not readable or not a report.

### `GET /web/reports/{id}/file?format=pdf|xlsx|docx&ts=<timestamp>`

The bytes of one output. `ts`: the PDF `timestamp` (format `pdf`) or the `xlsx` / `docx` timestamp (format `xlsx` / `docx`) from the
list, ISO 8601; without `ts` the newest; without `format` `pdf`. Content type `application/pdf` or
`application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` or
`application/vnd.openxmlformats-officedocument.wordprocessingml.document`, `Content-Disposition` with the stored file name
(`inline` for PDF when `?inline=true`, else `attachment`), nosniff, `Cache-Control: private, no-store`, and for
attachments `Content-Security-Policy: default-src 'none'; sandbox` (not for inline PDFs, the browsers' PDF viewers
do not run in a sandbox). 404 if the
report is not readable or the output does not exist; 400 for an unknown `format` or an invalid `ts`.

### Report on demand (R04): `GET|POST /web/reports/{id}/on-demand`

`GET`: `{id, name, schedule, timeZone, canRequest, reason, periods, requests}`. `schedule` DAILY … YEARLY or null
(custom / none: cannot be requested, `reason` `schedule`); `canRequest` needs write right on the report (else
`reason` `rights`). `periods`: `{start, end, current}` in the report's time zone, the running period first, then
twelve before it. `requests` (last four weeks, newest first, at most 20): `{id, start, end, requestedAt,
requestedByName, mine, mail, status, message, statusAt, pdf, xlsx, docx}`, `status` PENDING, RUNNING, DONE, FAILED or
EXPIRED (pending and older than seven days). 404 if the report is not readable.

`POST` `{start, mail}`: `start` must be the start of a period of the schedule and not in the future; stores the
request for JEReport (see docs/REPORTS-ENMS.md "Report on demand") and answers 201 with the request as listed. 400
invalid JSON / start / schedule or `mail` without an e-mail address in the user's account, 403 no write right, 404
not readable, 429 three requests of the report are open. With `mail` the addresses of the user's account are stored
in the request (`mailTo`).

`GET /web/reports/{id}/on-demand/{requestId}/file?format=pdf|xlsx|docx[&inline=true]`: the file of a finished request
(sample of "On Demand Report PDF" / "On Demand Report" / "On Demand Report DOCX" with the request id as note); headers as for
`/web/reports/{id}/file`; 404 if there is none.

### Dashboards

Report links of dashboards (`Report-Link` widgets, `link.kind` `REPORT`; image widgets cannot link reports) now lead to the report in the web app
(`/app/reports?id=<id>`) when the report is readable.

### Navigation

`modules` additionally holds `reports`: number of readable reports (not in the recycle bin).

## Contracts and energy invoices (W4.7)

View only, like the Control Center's "Accounting Plugin" (`plugin/accounting/AccountingPlugin`, tabs "Enter data"
and "Configuration"; class files in `var/classes/AccountingPlugin`). The cost calculation (tab "View",
TRC templates) follows in W4.8. Objects are found by class across the tree like the Control Center, only those the
user may read and not in the recycle bin.

### `GET /web/contracts?lang=de`

```json
{
  "groups": [
    {
      "kind": "suppliers",
      "objects": [
        {
          "id": 23901, "name": "Strom - Energieversorger Nord", "className": "Electricity Supply Contractor",
          "classLabel": "Stromlieferant", "path": "Energieverträge / Energielieferung",
          "site": { "id": 23053, "name": "Musterwerk" },
          "contractor": { "id": 23910, "name": "Energieversorger Nord", "readable": true },
          "attributes": [
            { "name": "Energy Price HT", "label": "Arbeitspreis HT", "type": "number", "value": 0.28, "unit": "€/kWh",
              "timestamp": "2026-01-01T00:00:00.000+01:00", "history": true },
            { "name": "Demand Charge", "label": "Leistungspreis", "type": "ranging",
              "value": [ { "from": 0, "to": 100, "value": 12.5 } ], "unit": "€/kW", "timestamp": "…", "history": true }
          ]
        }
      ]
    }
  ],
  "configurations": [
    { "id": 23950, "name": "Strom Musterwerk", "path": "Energieverträge / Abrechnung", "site": { "id": 23053, "name": "Musterwerk" },
      "contractNumber": "V-1001", "contractType": "ELECTRICITY", "marketLocation": "DE…", "contractDate": "2025-12-01",
      "firstRate": "2026-01-01", "periodOfNotice": "2027-09-30", "start": "2026-01-01", "end": "2027-12-31",
      "energyType": "ELECTRICITY" }
  ]
}
```

- `groups[].kind`, in this order: `suppliers` ("Energy Supplier" and subclasses), `meteringOperators` ("Energy
  Metering Point Operator" and subclasses), `gridOperators` ("Energy Grid Operator" and subclasses), `contractors`
  ("Energy Contractor" and subclasses), `dues` ("Governmental Dues"). Empty groups are left out. Objects sorted by
  site, path, name like the reports.
- `classLabel`: translated class name (`lang`, fallback English), `label`: translated attribute name, both from the
  class i18n (`var/i18n/AccountingPlugin`, as the Control Center shows them; fallback the name).
- `attributes`: all attributes of the class in the class's order, except `Contractor` (given as `contractor`, an
  object target "id" or "id:attribute" as `TargetHelper`; `null` if empty) and file attributes. `type`: `number`
  (Double/Long, `value` latest sample, `unit` display unit as `ResourceWebRegisters.unitLabel`), `ranging`
  (Ranging Value JSON parsed with `RangingValues`, `value` = list of `{from, to, value}`), `text` (everything else,
  latest value as string). `value`/`timestamp` `null` if no sample. `history`: more than one sample exists.
- `contractor`: `{ "id", "name", "readable" }` (`name` only if readable and not in the recycle bin), also `null` for
  classes without `Contractor`. `ranging`: `[]` if the JSON cannot be parsed. `unit` is `null` for `text`.
  Passwords are left out like files.
- `configurations`: readable "Accounting Configuration" objects, sorted like the objects; the contract fields come from
  the JSON file of `Template File` (a file attribute; `SelectionTemplate` / `AccountingTemplateHandler.toJsonNode`):
  `contractNumber`, `contractType`, `marketLocationNumber` → `marketLocation`, `contractDate`, `firstRate`,
  `periodOfNotice`, `contractStart` → `start`, `contractEnd` → `end`. The Control Center stores the dates (also
  `periodOfNotice`, a date picker there) as ISO date times; they are given as `yyyy-MM-dd`, texts that are no date
  unchanged. `contractType` holds the energy type (`ContractType`: `ELECTRICITY`, `GAS`, `COMMUNITY_HEATING`; the
  Control Center labels it "energy type"); `energyType` is the same value if it is one of these, else `null`.
  Missing/empty keys, a missing or unparseable file: `null`. The calculation inputs/outputs of the JSON are not
  returned.

### `GET /web/contracts/objects/{id}/history?attribute=Energy%20Price%20HT&limit=100`

Price history of one number or ranging attribute of a readable object of the classes above, newest first:
`{ "unit": "€/kWh", "type": "number", "samples": [ { "timestamp": "…", "value": 0.28 } ] }` (ranging: `value` =
list of `{from, to, value}`). `limit` 1–500, default 100 (`≤ 0` → 100, more than 500 → 500). 404 if the object is not readable / not such a class or
the attribute is unknown or not number/ranging.

### `GET /web/invoices?from=2025-11-01&to=2026-11-30&timeZone=Europe/Berlin`

Energy invoices (class "Energy Invoice", see `docs/ENERGY-INVOICES.md`) the user may read, whose `Period Start`
(else `Invoice Date`) lies in the time frame. `from`/`to` days; default: the last 24 months up to the end of the
current month (on 2026-11-11: `2024-12-01` to `2026-11-30`; only `to` given: the 24 months up to `to`); `to`
before `from` or more than 10 years → `400`.

```json
{
  "invoices": [
    {
      "id": 24601, "number": "EN-202610-S", "date": "2026-11-03", "format": "ZUGFeRD 2.3 EN16931",
      "seller": "Energieversorger Nord", "buyer": "Sun and Charge Demo",
      "periodStart": "2026-10-01", "periodEnd": "2026-10-31", "medium": "ELECTRICITY", "meterPoint": "DE0…01",
      "consumption": 41250.0, "consumptionUnit": "kWh", "net": 11550.0, "tax": 2194.5, "gross": 13744.5, "currency": "EUR",
      "credit": false, "file": "EN-202610-S.pdf",
      "path": "Energieverträge / Energierechnungen / Strom", "site": { "id": 23053, "name": "Musterwerk" }
    }
  ],
  "truncated": false
}
```

- Newest period first (same day: higher id first), at most 2000 (`truncated`). Invoices without `Period Start` and
  `Invoice Date` are not listed. Dates `yyyy-MM-dd`. Values are the latest samples of the attributes; `consumptionUnit` the display
  unit of `Consumption`; `credit`: gross amount < 0 (credit notes are stored negative). `file`: stored file name of
  `Invoice File`, `null` if none.

### `GET /web/invoices/{id}`

One invoice as above plus `sellerVatId` and `items`: the parsed `Line Items` JSON as stored (`[]` if empty or not
parseable or no array). 404 if not readable.

### `GET /web/invoices/{id}/file`

The original PDF/XML of `Invoice File` (content type from the bytes: `application/pdf` or `application/xml`, `application/octet-stream` for anything
else; without stored file name the object name plus `.pdf`/`.xml`;
`?inline=true` only for PDF), same headers as the reports' file endpoint. 404 if not readable or no file.

### Navigation

`modules` additionally holds `contracts` (number of readable objects of the groups above plus configurations) and
`invoices` (number of readable "Energy Invoice" objects).

## Cost and result calculation (W4.8)

View only, like the Control Center's "Accounting Plugin" tab "View" and the "Template Result Calculation" (TRC)
plugin (`plugin/dtrc/OutputView`, `TemplateHandler`, `TemplateInput`, `RCTemplate`). A **template** ("Result
Calculation Template", JSON in `Template File`: `templateInputs`, `templateFormulas`, `templateOutputs`,
`intervalSelectorConfiguration`) defines inputs, formulas and an output grid. An **accounting configuration**
("Accounting Configuration", JSON in `Template File`: `templateSelection` = template id, `selectedInputs` = the
inputs bound to objects, contract fields) applies a template to concrete objects.

**Shared calculator:** the evaluation moves from the Control Center into JECommons (`org.jevis.commons.trc`, Java 8,
no JavaFX): models (`RCTemplate`, `TemplateInput`, `TemplateFormula`, `TemplateOutput`, `SelectionTemplate`, …) and
a `ResultCalculator` that resolves the time frame, aggregates the inputs, orders dependent formulas and evaluates
them with `CalcExpressions`. The Control Center's `OutputView` uses the same calculator, so both show the same numbers.
**Fixed against the old Control Center:** per time step all inputs of a formula (and the results of the formulas it
uses) are substituted (the old code kept only the last one, so the time steps failed and it fell back to the values of
the first time step), and variables are substituted as whole names (a variable `a` no longer replaces part of `ab`).
Time steps at which an input has no value are skipped; if no time step can be evaluated or the result is `0`, the
formula is evaluated once with the first value of every input (the old fallback). Formulas without output that other
formulas use are calculated (the old code used `0`); a formula that cannot be evaluated (e.g. division by zero) has
no result (`null`, the other formulas use `0`) instead of a missing output. `YEARLY_VALUE` is prorated to the whole days
of the time frame (November = 30 days; the old code counted from the first to the last day, i.e. one day less), and a
time restriction with a fixed time frame and reducing time frame "none" (`NONE`, offered by the restriction dialogs)
runs from the start of the fixed time frame to the end of the requested one, e.g. the peak of the year up to the end
of the month (the old code had this case but never reached it and ignored the restriction). Unchanged on purpose:
`YEARLY_VALUE` only uses a sample inside the calendar year of the start of the time frame (no sample in that year =
no value and a warning, also in the old Control Center), so yearly amounts need one sample per year. Everything else (NaN/infinite → 0, quantity units summed,
other units averaged over the time steps, `YEARLY_VALUE` spread over the time steps, `NON_PERIODIC` carried forward,
`RANGING_VALUE`, time restrictions with fixed/reducing time frame, text inputs and the `Name` attribute) behaves as
before.

### `GET /web/costs`

```json
{
  "configurations": [
    { "id": 23950, "name": "Strom Musterwerk", "path": "Energieverträge / Abrechnung", "site": { "id": 23053, "name": "Musterwerk" },
      "template": { "id": 23960, "name": "Stromkosten", "readable": true } }
  ],
  "templates": [
    { "id": 23960, "name": "Stromkosten", "path": "Berechnungen / Vorlagen", "site": { "id": 23053, "name": "Musterwerk" } }
  ]
}
```

Readable objects not in the recycle bin, sorted like the reports. A configuration whose template is missing or not
readable has `template.readable: false` (still listed, the result answers `409`).

### `GET /web/costs/{id}?lang=de`

`{id}` is a configuration or a template.

```json
{
  "id": 23950, "kind": "configuration", "name": "Strom Musterwerk", "templateName": "Stromkosten",
  "timeFrames": [ { "id": "P1M", "name": "Monat" }, { "id": "P1Y", "name": "Jahr" } ],
  "defaultTimeFrame": "P1M",
  "contract": { "contractNumber": "V-1001", "marketLocation": "DE…", "energyType": "ELECTRICITY", "start": "2026-01-01", "end": "2027-12-31" },
  "inputs": [
    { "id": "i1", "variableName": "verbrauch", "label": "Verbrauch", "objectClass": "Clean Data",
      "selectable": false, "selected": { "id": 23684, "name": "Bereinigte Daten", "readable": true }, "options": [] }
  ],
  "grid": { "rows": 12, "columns": 3 }
}
```

- `timeFrames`: the time frames enabled in the template's `intervalSelectorConfiguration`, in the Control Center's
  order (`TimeFrameFactory.getReduced`), names translated; `defaultTimeFrame` the first.
- `contract`: only for configurations (same fields as `/web/contracts` `configurations`), else `null`.
- `inputs`: the object selectors of the Control Center's input pane: one per input with `group: false` (sorted by
  variable name), then one per `objectClass` for the other inputs (they share one object; `id`/`variableName` of the
  first input, `label` = the variable names joined by `, `). For a configuration they are bound (`selectable: false`,
  `selected` = the configured object; not readable: `{ id, name: null, readable: false }`; an input without object
  uses the object of its group or the first option, like the Control Center). For a template the Control Center lets
  the user pick an object of `objectClass` (exactly that class, filtered by the input's `filter`: every word in the
  name, for clean data "data row \ clean data"): `selectable: true`, `options` = readable objects of that class
  (`{ id, name }`, sorted by name, max 500), `selected` = the first option (the Control Center selects the first
  object; templates store no object) or `null`.

### `POST /web/costs/{id}/result`

```json
{ "timeFrame": "P1M", "from": null, "to": null, "timeZone": "Europe/Berlin", "selections": { "i1": 23684 } }
```

- `timeFrame`: one of `timeFrames`, resolved at "now" in `timeZone` like the Control Center's interval selector
  (the current month etc.); or `CUSTOM` with ISO `from`/`to` (max 10 years, else `400`; also if `CUSTOM` is not
  enabled in the template). `P10Y` covers 10 years (the Control Center's `TimeFrameFactory` 5, see the dashboards).
- `date` (optional, ISO): reference date of the period for the time frames other than `CUSTOM` (e.g. a day in
  September for "Monat" = September); missing or in the future = now. The answer has `previous`/`next`: reference
  dates of the neighbouring periods (as the dashboards' arrows; `next` is `null` when the current period is shown,
  both `null` for `CUSTOM`). The web app shows them as arrows next to the period and keeps `date` in the URL (`d`).
- `selections`: only for templates; input id (the `id` of an `inputs` entry) → object id (must be one of the
  `options`, else `400`; it applies to all inputs of the entry). Missing selections use `selected`. For
  configurations `selections` may be missing, `null` or empty and is ignored.
- `400` answers have a plain text message (also: missing/unknown `timeFrame`, unknown `timeZone`, invalid JSON).

```json
{
  "from": "2026-11-01T00:00:00.000+01:00", "to": "2026-11-30T23:59:59.999+01:00",
  "rows": 12, "columns": 3,
  "cells": [
    { "row": 0, "column": 0, "rowSpan": 1, "columnSpan": 2, "kind": "value", "name": "Arbeitspreis", "nameBold": false,
      "value": 1234.56, "text": null, "unit": "€", "resultBold": true, "tooltip": null,
      "analysis": { "objectId": 23684, "attribute": "Value", "from": "2026-11-01T00:00:00.000+01:00", "to": "2026-11-30T23:59:59.999+01:00" } },
    { "row": 1, "column": 0, "rowSpan": 1, "columnSpan": 3, "kind": "separator", "orientation": "horizontal" }
  ],
  "warnings": [ "Formel \"Netz\": Eingabe \"leistung\" hat keine Werte im Zeitraum" ],
  "segments": [
    { "from": "2026-11-01T00:00:00.000+01:00", "to": "2026-11-14T23:59:59.999+01:00", "days": 14, "values": [ 0.25, null ] },
    { "from": "2026-11-15T00:00:00.000+01:00", "to": "2026-11-30T23:59:59.999+01:00", "days": 16, "values": [ 0.30, null ] }
  ]
}
```

- `cells`: one per template output. `kind`: `value` (formula result as number; `null` if it could not be
  calculated, the Control Center shows "-"), `text` (text formula: `text` set), `label` (output without formula:
  `name` and formatting, `value`/`text` `null`), `separator` (`orientation` `horizontal` if `columnSpan > 1`, `vertical` if `rowSpan > 1`).
- `analysis`: only if the output has "show analysis link", its formula has exactly one input (the Control
  Center's analysis button) and its object is readable; `from`/`to` is the time frame of the formula (with its time
  restriction); the web app links to an ad-hoc chart of that row for that time frame.
  Outputs with a manual data link (`link`/`target`) get no editing in the web.
- `segments` (R06, docs/COST-CALCULATION.md): the price periods when a price changes inside the time frame (at least
  two), else empty. `values` has one entry per `cells` entry (same order): the number of a `value` cell in that period,
  `null` for the other kinds. The `cells` values are the sums or day-weighted averages of the periods. The web app
  shows tabs "Gesamt" and one per period above the grid.
- `warnings`: formulas that failed (expression error) or depend on themselves, inputs without object, not readable or
  without values, tariff zone (HT/NT) of values coarser than one hour or unreadable "HT Times"; translated (German/English by the first `Accept-Language`, fallback English).
- Rights: the configuration/template and the bound objects must be readable; an input whose object is not readable
  counts as having no values (warning), it is never read. `404` if `{id}` is not readable, `409` if a configuration's
  template is missing or unreadable.

### Navigation

`modules` additionally holds `costs`: number of readable accounting configurations plus result calculation
templates.

## Editing, stage E1: alarms, notes, manual values, appointments and maintenance

The first write endpoints of the web app. Data is written exactly as the Control Center writes it, so both stay
interchangeable.

**Common rules**

- Rights are checked on the server for every write with the logged-in user's rights, with the same rules as the
  generic sample/object resources (`ResourceSample`, `ResourceObject`, `UserRightManagerForWS`, including the
  execute exceptions for "Data Notes", "User Data" and "Alarm Configuration"). `403` with a plain-text reason if not
  allowed, `404` if the object is not readable or in the recycle bin.
- Every write is logged with `SQLDataSource.logUserAction` (`CREATE_SAMPLE`, `DELETE_SAMPLE`, `CREATE_OBJECT`,
  `UPDATE_OBJECT`) with details in the existing format plus the web action, e.g. `24202:Alarm Checked|1|web:alarm-confirm`.
- Read answers carry what the user may do (`canConfirm`, `canWrite`, `canEnter`, …) so the web app shows buttons only
  where they work; the server checks again.
- Concurrency: edits of existing entries send the `version` they were loaded with (timestamp of the latest sample of
  the edited attribute, ISO). If the stored version differs, `409` with the current entry as JSON body; nothing is
  written.
- Bodies are JSON; `400` with a plain-text message for invalid input. `version` is required wherever it is listed:
  missing or null → `400` `version missing` (no legacy call without version). No cookies are used (Bearer token), so no CSRF
  token is needed.
- The read-only notices in the views ("Nur Ansicht …") are replaced by the edit controls where the user has rights.

### Alarms

- `GET /web/alarms`: each line and each of its `configurations` has `canConfirm` (write or execute right on the
  configuration).
- `POST /web/alarms/acknowledge` with `{ "checked": true|false, "items": [ { "alarm": "<key>", "configurations":
  [24202, …] }, … ] }` (at most 5000 items; the configurations as listed for the line) → `{ "acknowledged": [ids],
  "refused": [ids], "checkedBy": "<account>", "checkedAt": "…" }`. Writes one sample of `Alarm Acknowledgements` per
  allowed configuration with all its keys of the request (`ack` for `checked: true`, else `undo`) and the note
  `Checked by <account>` / `Unchecked by <account>`. Configurations that are not readable, enabled "Alarm
  Configuration" objects or that the user may not confirm are listed in `refused` (no `403` for the whole request);
  an invalid key or body answers `400`. Logged `web:alarm-confirm`. (Replaces `POST /web/alarms/configurations/{id}/confirm`
  and `/web/alarms/confirm-all` of stage E1, which confirmed whole configurations.)

### Notes

- `GET /web/notes` and the analysis `notes`: each note additionally has `canEdit` (write or execute right on the
  notes object), `canDelete` (execute or delete right, the rule of the generic sample delete) and `version`; analysis
  notes also get `id` (`<notesObject>-<epoch ms>`) and `notesObject` (same format as in the notes list). Each row
  (`row` in notes) has `canAddNote`. Rows in the notes list answer additionally carry `notesTarget`: the id (number)
  of the row the notes are stored below (see below), null if notes cannot be stored for this row.
- Analysis data (`POST /web/analyses/{id}/data`): every row additionally has `rowClass` (class of the row object, null
  if not readable), `canAddNote` and `canEnter` (raw "Data"/"Base Data" row outside the recycle bin with write right,
  see manual values); pie rows too.
- **Where a note is stored** (like the analysis note dialog `DataPointNoteDialog`): the target row is the row itself if
  it is a raw "Data" (or other non-clean) row, or the raw parent if the row is "Clean Data" (or subclass). The notes
  object is the first readable "Data Notes" child of the target row; if there is none, a "Data Notes" object named
  `<target row name> Notes` is created below the target row (needs create right; execute suffices for Data Notes;
  additionally write or execute right on the target row, because the new object gets its owners). "First" = lowest id.
- `POST /web/rows/{rowId}/notes` with `{ "timestamp": "…", "text": "…", "tags": ["4", "13"] }` → the note in the notes
  list format. Writes samples at `timestamp` (to the second; milliseconds dropped) to `Value` (text), `Tag` (ids
  joined with `;`, e.g. `4;13`) and `User` (account name). `409` if a note already exists at that timestamp on that
  notes object. If the user may write the target row and a `Value` sample exists at the timestamp, `,userNotes` is
  appended to its note (as the Control Center does), once. Timestamps without offset (all note endpoints) are read in
  the time zone of the query parameter `timeZone` (default: server), answers are printed in it.
- `PUT /web/notes/{noteId}` (`noteId` = `<notesObject>-<epoch ms>` as in the list) with
  `{ "text": "…", "tags": [...], "version": "…" }` → updated note. Overwrites `Value` and `Tag` at the same timestamp,
  `User` becomes the editing account; the note field of the `Value` sample is kept. `version` = the list field
  `version`: the first 16 hex digits of SHA-256 over text, tags and user of the note (the samples table keeps the
  insert time when a sample is overwritten, so a timestamp cannot detect a concurrent edit). `tags` may be left out
  (unchanged). Order of checks: `404`, `403`, `400`, `409`.
- `DELETE /web/notes/{noteId}?version=…` → `204`. Deletes the samples of `Value`, `Tag` and `User` at that timestamp
  and removes the `,userNotes` marker from the row sample if present.
- Tags: ids `0`–`13` of `NoteTag`; unknown or custom tag texts in `tags` are rejected with `400` (custom tags from old
  data are kept when the tags are not changed). `tags: []` (or no `tags` on POST) = no tag (empty `Tag` sample).

### Manual values

- `GET /web/rows/{id}/entry` → what the entry dialog needs:
  `{ "id", "name", "unit", "canEnter", "canDelete", "counter": true|false, "period": "PT15M"|"P1D"|"P1M"|…, "mode":
  "SPECIFIC_DATETIME"|"DAY"|"MONTH"|"YEAR", "timeZone": "Europe/Berlin", "suggestedTimestamp": "…" | null, "last": { "timestamp", "value" } | null,
  "limits": { "min": …, "max": … } | null }`. Only for raw "Data" and "Base Data" rows (`404` otherwise).
  `canEnter` = write right on the row, `canDelete` = delete right (generic sample delete). `timeZone` = time zone of
  the site (`WorkDays`). `mode` from the row's `Period` like `DataTypeBox` (P1D/P1W → DAY, P1M → MONTH,
  P1Y → YEAR, else SPECIFIC_DATETIME; counters always DAY). `suggestedTimestamp` = next period after the last sample
  (`PeriodHelper.getNextPeriod`, null without samples; without `Period` → SPECIFIC_DATETIME). `counter` = "Conversion to Differential" of the Clean Data child (or the row itself
  for Base Data). `limits` = first limit step of the Clean Data child.
- `POST /web/rows/{id}/values` with `{ "timestamp": "…", "value": 123.4, "confirm": false }` → `201`
  `{ "timestamp", "value", "warnings": [] }` (`?lang=` or `Accept-Language` for the texts). The timestamp (ISO date or
  date-time; without offset in the site's time zone; for DAY/MONTH/YEAR only the date in that zone counts, so
  `suggestedTimestamp` can be sent back as is) is aligned by `mode` (YEAR → Jan 1 00:00, MONTH → day 1,
  DAY → 00:00 in the row's/site's time zone, with the custom-workday shift of `EnterDataDialog`). Writes a Double
  sample to `Value` with the note `Manuelle Dateneingabe <now>` (the Control Center's `menu.file.import.manual` text in
  the user's language + timestamp). Then deletes the dependent calculation outputs from that timestamp on
  (`CommonMethods.cleanDependentObjects`, computed on the read-only `LocalDataSource`), so JECalc recalculates; only
  rows the user may delete samples of are reset (others are skipped and logged, like the Control Center whose delete
  the server refuses).
- Plausibility like `EnterDataDialog`: a counter value lower than the last reading, or a value (counter: difference to
  the reading one period earlier) outside the limits, answers `409` with `{ "timestamp", "value", "warnings": ["…"] }`
  unless `confirm` is
  true. An existing sample at the aligned timestamp also gives a warning (overwrite needs `confirm`).
- Registers (`GET /web/registers/meters` and `/basedata`): each row additionally has `canEnter` (meters: for the data
  row of the meter's "Online ID" if it points to `Value`; the entry/value endpoints are then called with that row id
  `target.id`). `GET /web/registers/objects/{id}/history` additionally has `rowId` (the row of the samples) and per
  sample `manual` (note starts with the manual-entry text in any language) and `canDelete` (`manual`, attribute `Value`
  of a raw row and delete right on it).
- `DELETE /web/rows/{id}/values?timestamp=…` → `204`; only samples whose note starts with the manual-entry text (any
  language) may be deleted this way, else `403`; needs delete right on the row (generic rule). The dependent rows are
  reset from that timestamp as after an entry. `404` if there is no sample at exactly that time.

### Appointments and maintenance

- `GET /web/appointments` / `GET /web/maintenance`: each entry additionally has `canWrite` and `version` (timestamp of
  the latest `Data` sample).
- `POST /web/appointments/{id}/done` with `{ "version": "…" }` → the updated entry. Uses
  `AppointmentLogic.complete(entry, now)` (non-recurring: status DONE; recurring: next due date, status stays OPEN,
  `lastDone` set), writes the JSON as a new `Data` sample at now and renames the object to the title (as
  `EntryStore.write`/`rename`). Needs write right (`403`); `400` if the entry is already DONE or has no valid data.
  `version` must be sent (`400`), `409` with the current entry if it differs.
- `POST /web/maintenance/{id}/status` with `{ "status": "PLANNED"|"IN_PROGRESS"|"DONE", "version": "…" }` → the
  updated entry. Uses `MaintenanceLogic.changeStatus(entry, status, now)` (`doneAt` set or cleared). Mails follow from
  JENotifier as today (the "finished" mail only if an inform was sent or requested).

## Editing, stage E2: action plans, nonconformities, legal register

Create, edit and (soft-)delete items of the three ISO modules and manage their attachments. Data is written as the
Control Center writes it (`ActionData`, `NonconformityData`, `ObligationData` in `JEVisControlCenter/.../plugin/
{action,nonconformities,legal}/data`), so both stay interchangeable. The common rules of E1 apply (server-side
rights per write, `logUserAction` with `web:<action>`, `version` required on changes of existing entries → `409` with
the current entry on conflict, `400 version missing`, plain-text `400`/`403` messages).

**Storage (unchanged):** each item is an object ("Action", "Nonconformity", "Obligation") with one FILE attribute
`Data`; every save writes a new file sample at now named `DataModel_v2_<yyyyMMddHHmm>.json` with the item JSON. The
server patches the **latest stored JSON as a tree** (Jackson `ObjectNode`): only the fields sent are changed, every
other key (unknown keys, `Attachment`, NPV `Years`, legacy spellings such as `Nr`/`No`, `Desciption`) stays as stored.
Dates are sent as `yyyy-MM-dd` (`null` or `""` clears the date; anything else → `400`) and written as
`yyyy-MM-dd'T'HH:mm:ss.SSSXXX` at 00:00 in the site's time zone (date pickers); NaN/Infinity stay
unquoted; nonconformities and obligations keep writing `null` for empty dates, actions omit empty keys (as the CC).
If two saves fall into the same second, the second waits until the next second (no overwritten sample).

**Read answers** (`GET /web/actionplans`, `/web/nonconformities`, `/web/legal`) additionally carry per plan
`canCreate` (create right for the item class below the plan's item directory, or below the plan if the directory is
missing — the server creates the directory then, as the CC does) and per item `version` (timestamp of the latest
`Data` sample, ISO), `canWrite`, `canDelete` (write **and** delete right) and `canAttach` (create right for "File"
below the item). `GET /web/objects/{id}/attachments` additionally has `canDelete` per attachment (delete right on the
"File" object).
`GET /web/actionplans`: if a plan's `statuses` contain none of the translations of `plugin.action.status.done`, the
done status is appended in the request language (`?lang=`, else `Accept-Language`, else German like the CC's default
statuses); the same for `plugin.action.status.open`.

**Validation answers:** `400` for invalid field values (unknown or read-only keys, wrong types, values outside the
plan's lists, empty title, nonconformity requirement check) is JSON `{ "messages": ["…", …] }` with
`Content-Type: application/json`, all problems of the request at once. Other `400`s (invalid JSON body,
`version missing`, invalid version) stay plain text as in E1.

### Editable fields (request keys = the stored JSON keys)

- **Action:** `Title`, `Description`, `Note`, `Responsible`, `Distributor`, `Planned Date`, `Done Date`,
  `Status Tags` (one of the plan's statuses), `Field Tags` (list → stored `;`-joined), `Medium Tags` (a medium id of the
  plan), `SEU Tags` (list → `;`-joined), `Correction`, `Follow Action`, `Alternative Measures`, `Affected Process Note`,
  `Energy Flow Note`, `Evaluation Note`, `Check List` (object of booleans, stored keys, merged into the stored object:
  keys not sent, unknown keys and `New EnPI` stay). Not editable on the web: `No`, `Create Date`, `From User`, `NPV`,
  `Consumption`, `EnPI` (calculated by the Control Center), `Check List`.`New EnPI`.
  If `Status Tags` is set to a "done" status (the translations of `plugin.action.status.done` in any language, e.g.
  "Erledigt", "Done") and `Done Date` is empty, `Done Date` becomes today (as `GeneralTab`). The object is renamed to
  `"<prefix> %03d - <title cut at 50>"` (as `ActionData.commit`).
- **Nonconformity:** `Title`, `Responsible Person`, `Description`, `Cause`, `Immediate Measures`, `Corrective Actions`,
  `Action`, `Medium` (a medium name of the plan), `SEU`, `Field Tags` (list, stored as JSON array), `Planned Date`,
  `Done Date`, `Check List`. Not editable: `Nr`, `Creator`, `Create Date`. Saving runs the Control Center's
  requirement check (`NonconformityItem.warnings` / `NonconformityData.checkForRequirements`): violations answer
  `400` with the messages. Renamed to `<prefix><nr>` as the CC does.
- **Obligation:** `title`, `Designation`, `Description`, `importance for the company`, `link`, `category` (one of the
  plan's categories), `scope` (one of the plan's scopes), `Relevance 50001` (boolean), `issue date`,
  `current version date`, `Date of Examination`. Not editable: `Nr`, `uuid`. Renamed to the nr as the CC does.
- Values outside the plan's lists (status, medium, field, SEU, category, scope) answer `400`; old stored values that
  are no longer in the list are kept when not changed and may be sent back unchanged. Allowed statuses are the plan's
  statuses plus the "done" translations. Empty values are always allowed (except the title).
- `Title` (`title` for obligations) is required on create and cannot be cleared (`400`).

### Endpoints (`{kind}` = `actions` | `nonconformities` | `obligations`)

- `POST /web/{kind}/plans/{planId}/items` with the editable fields, flat (`{ "Title": … }`) or as
  `{ "fields": { … } }` → `201` the new item (list format). Fields not sent get the CC's empty defaults; an action's
  status defaults to the translation of `plugin.action.status.open` in the request language. Creates the
  item directory if missing, creates the object named by the number, assigns **`Nr`/`No` = highest number of all items
  of the plan + 1**, counting deleted items and items the user cannot read (the server reads them with its own
  rights for this count only; nothing else of them is returned), sets `Create Date` = today (actions,
  nonconformities), `From User`/`Creator` = the user's first and last name (account name if empty), `uuid`
  (obligations), writes the JSON, renames. Needs create right. A failure after creating the object deletes it (and a
  directory created by the request) again. Objects in the recycle bin are not counted (their parent link is gone).
- `PUT /web/{kind}/items/{id}` with `{ "version": "…", "fields": { … } }` → the updated item. Needs write right.
- `DELETE /web/{kind}/items/{id}?version=…` → `204`. Soft delete as the CC: writes the JSON with `"Deleted": true`.
  Needs write **and delete** right (stricter than the CC, which only needs write). The item disappears from the lists.
  `409` with the current item as for PUT. Order of checks for PUT/DELETE: `404`, `403`, `400 version missing`, field
  validation `400`, `409`, requirement check `400`.
- Attachments (all kinds): `POST /web/items/{id}/attachments` (multipart `file`, max 25 MB, any type; the stored
  file name is sanitised) creates a "File" child named like the file and writes the `File` sample → `201`
  `{ id, name, size, canDelete }`; needs create right for "File" below the item; `413` (plain text) if larger, `400`
  without file. The name loses path parts, control/format characters and `"<>:*?|;`, leading dots, `..`, and is cut
  to 200 characters (extension kept). Items marked deleted answer `404`. `DELETE /web/attachments/{fileId}` → `204`,
  moves the "File" object to the recycle bin (as the CC's `FileTableView`); needs delete right on it and the parent must
  be an action, nonconformity or obligation (`404` otherwise). Download stays `GET /web/files/{id}`.

## Editing, stage E3: analyses

Create, change, copy and delete analyses with everything the Control Center's analysis dialog edits
(`NewSelectionDialog`: tabs `CommonSettingTab`, `ChartTab`, `DayFilterTab`, row table `SelectionTable/*`). The common
rules of E1 apply (server-side rights per write, `logUserAction` with `web:<action>`, `version` required on changes →
`409` with the current analysis, `400 version missing`, plain-text `400`/`403`).

**Storage (as `AnalysisHandler.saveDataModel`):** a new file sample at now in the attribute "Analysis File" of the
"Analysis" object, named `<local name in the request language>_<yyyyMMddHHmmss>.json`, content as
`AnalysisHandler.toJsonNode(dataModel)` (pretty printed, `"type": "AnalysisHandler"`). The JSON is written by a new
headless `AnalysisWriter` in `org.jevis.commons.chart` (counterpart of `AnalysisReader`, Java 8 compatible). Keys of
the stored JSON the writer does not know are kept: the writer starts from the latest stored JSON and patches it —
top level as a whole; charts matched by `chartId`; rows matched by `id` + `attributeString` within their chart. New
charts/rows get the CC's keys only. Not written, as in the CC: time frame and per-row
`aggregationPeriod`/`manipulationMode` (they come from the toolbar, OpenJEVis #2358; stored ones of old files are
kept untouched). Analyses still in the legacy format ("Data Model"/"Charts") are written in the current format on
their first save (as the CC does); the legacy attributes are not changed. If two saves fall into the same second,
the second waits until the next second.

**Rights (as `SaveAnalysisDialog`):** create = create right for "Analysis" below an "Analyses Directory"; change =
write right on the analysis; delete = delete right; rename = write right. Names are unique within a directory
(`409` `{ "nameTaken": true, "id": <existing id> }` on create/rename/copy with a name that exists; the web app then
offers to overwrite, which is a `PUT` on the existing analysis).

### Reading

`GET /web/analyses/{id}` (W2) additionally carries everything needed for editing (all additive):

- top level: `version` (timestamp of the latest "Analysis File" sample, or of the legacy "Data Model" sample, ISO;
  `"none"` if the analysis has never been saved), `canWrite`, `canDelete`, `directoryId` (parent "Analyses
  Directory", `null` if the parent is something else), `forcedInterval`, `dayFilter`
  `{ "weekdays": "…", "holidays": false, "dates": "…" }` (stored strings as in the file), `limitLines`
  `[{ "value", "label", "color", "axis", "fill" }]`;
- per chart: `fractionDigitsAuto`, `filterEnabled`, `coloringEnabled`, `showColumnSums`, `showRowSums`, `dayStart`,
  `dayEnd` (`HH:mm:ss` or `null`), `filterTexts` (object);
- per row: `rowClass` (already there), `unitPrefix`, `unitFormula`, `unitLabel` (stored unit; `unit` stays the
  display label), `calculationId`, `interval` `{ "enabled": false, "start": null, "end": null }`, `css`.

Limit lines and table options are now also applied by the web view (as in the CC): limit lines as horizontal lines
on their axis, table sums/colouring/filter in table charts. The day filter is already applied by the data endpoint.

### Writing

The **definition** sent is the GET answer's shape without the read-only keys (`id`, `names`, `defaults`, `version`,
`can*`, `directoryId`, per row `readable`, `unit`, `key`, `rowClass`, `calculationId`):
`{ "chartsPerScreen", "horizontalPies", "horizontalTables", "autoSize", "forcedInterval", "dayFilter", "limitLines",
"charts": [{ "id", "name", "type", "minFractionDigits", "maxFractionDigits", "fractionDigitsAuto", "height",
"orientation", "fixYAxisToZero", "xAxisTitle", "yAxisTitle", "groupingInterval", "colorMapping", "filterEnabled",
"coloringEnabled", "showColumnSums", "showRowSums", "dayStart", "dayEnd", "filterTexts", "rows": [{ "objectId",
"attribute", "name", "color", "axis", "chartType", "unitPrefix", "unitFormula", "unitLabel", "decimalDigits",
"calculation", "bubbleType", "interval", "timeOffset", "css" }] }] }`. Missing keys get the CC defaults. Charts are stored in the
order sent. `timeOffset` (tender point 03) is the relative time reference of a row: `{ "amount": -1, "unit": "YEARS" }` (units
`MINUTES`, `HOURS`, `DAYS`, `WEEKS`, `MONTHS`, `YEARS`, amount ≠ 0 and at most about ten years) or `null` (as the chart).
It says where the values come from: `-1 YEARS` loads last year's values of the time frame and shows them on the
chart's time axis (previous-year comparison that moves with the time frame), `-2 HOURS` pairs the outside temperature
of 10:00 with the heat of 12:00 in a scatter or bubble chart. A fixed own time frame (`interval.enabled`) has priority;
the editors offer either the one or the other. Stored as row key `timeOffset` only when used (a plain number is read as
minutes). The view answer carries `timeOffset` per row for the legend hint ("Strom (-1 Jahr)"). The Java 25 Control
Center (feature/j25-build) applies, edits and keeps it as well; older Control Centers drop it when they save.

Validation (`400` JSON `{ "messages": [...] }` with all problems, as in E2): chart ids unique and ≥ 0; enum values
(`type`, `chartType`, `orientation`, `colorMapping`, `bubbleType`, limit line `fill`) from the lists of W2 / the CC
enums; `axis` 0 or 1; colours `#rrggbb` or `#rrggbbaa`; `chartsPerScreen`, `horizontalPies`, `horizontalTables`
1–20; fraction digits 0–20; `dayStart`/`dayEnd` `HH:mm:ss`; every row object must be readable by the user and of a
selectable class (`Data`, `Clean Data`, `Base Data`, `Math Data`, `Forecast Data`, `String Data`, as
`TreeSelectionDialog`) with the attribute existing; rows the user may not read that are **already stored** may be
sent back by `objectId` + `attribute` and keep their stored settings, so saving does not drop them.
`calculation: true` sets `calculationId` on the server (`ChartTools.getCalculationId`: the calculation whose output
is the row); `400` if there is none. Unit fields must be one of `GET /web/rows/{id}/units` (or the stored unit).

- `POST /web/analyses?lang=de` with `{ "directoryId", "name", "definition" }` → `201` the new analysis (GET format).
  Creates the "Analysis" object below the directory (create right), writes the file. A failure after creating the
  object deletes it again. Name: trimmed, 1–100 characters, no control characters.
- `PUT /web/analyses/{id}?lang=de` with `{ "version", "definition", "name"? }` → the analysis (GET format). `name`
  renames the object (write right; unique in the directory).
- `POST /web/analyses/{id}/copy?lang=de` with `{ "directoryId", "name", "definition"? }` → `201` ("Speichern unter":
  the sent definition, or the stored one). Needs read right on the source and create right in the target directory.
- `DELETE /web/analyses/{id}?version=…` → `204`; moves the object to the recycle bin (as deleting in the CC). Needs
  delete right.
- Logged actions: `web:analysis-create`, `web:analysis-save`, `web:analysis-copy`, `web:analysis-delete`.

**Details settled in the implementation**

- `PUT`, `copy` with a definition and `preview` with an `id`: a key missing in a chart or row keeps the stored value
  (charts matched by `id`, rows by `objectId` + `attribute`); new charts/rows get the CC dialog defaults (row
  `chartType` `DEFAULT`, colour `#add8e6`, unit = display unit of the attribute, interval today 00:00 – now).
- A row `name` sent back equal to the object name keeps a stored empty name (`""`, the CC then shows the object name).
- Colours: `GET` answers `#rrggbb`; rows are stored as `0xrrggbbaa` (JavaFX `Color.toString`, alpha kept when only
  the RGB is unchanged), limit lines as `#RRGGBB` (as `UserLimitLine`). Unchanged values keep their stored spelling.
- `dayStart`/`dayEnd`: `HH:mm:ss` in the answer, `HH:mm` or `HH:mm:ss` accepted, stored as the CC's `HH:mm:ss.SSS`.
- File name: path and control characters of the local name become `_`.
- `PUT` with only `name` (no `definition`) renames without writing a new file; the version stays.
- `preview/data` also accepts `id` (stored unreadable rows may be sent back; workday of that analysis) and
  `directoryId` (workday for new analyses).
- `rows/tree` without `parent`/`q`: readable organisations and buildings without a readable organisation/building
  above them. `q` shorter than 2 characters and an invalid `parent` → `400`, an unreadable `parent` → `404`.
- Order of checks for `PUT`: `404`, `403`, `400 version missing`, validation `400`, `409` version, `409 nameTaken`.
- The CC picker's limits (max. 10 rows in a pie, one row in a heat map) are not enforced.
- Web app: "Neue Analyse" with a taken name offers "Vorhandene Analyse öffnen" instead of overwriting (an empty new
  analysis would replace a filled one); "Speichern unter" and rename offer overwrite.

### Helpers for the editor

- `GET /web/analyses/directories` → `[{ "id", "name", "path": "Org / Building / Analysen", "canCreate": true }]`:
  all "Analyses Directory" objects the user may read; `canCreate` = create right for "Analysis" there.
- `GET /web/rows/tree?parent=<id>&q=<text>&lang=de` → row picker. Without `parent` and `q`: the organisations the
  user may read. With `parent`: its readable children `[{ "id", "name", "class", "hasChildren", "selectable",
  "unit", "attributes": ["Value"] }]` — directories and buildings with `hasChildren`; `selectable` for the classes
  above (their children, e.g. the Clean Data below a Data row, are children in the tree); `unit` the display unit of
  `Value`. `q` (≥ 2 characters) searches by name below `parent` (or everywhere the user may read), max 200 hits,
  each with `path`. Names in the request language (local names), like the navigation.
- `GET /web/rows/{id}/units?attribute=Value` → `[{ "prefix", "formula", "label" }]`: the units offered for the row,
  as the CC's unit box (`ChartUnitBox` / `ChartUnits`), first the row's own unit. `404` if not readable.
- `POST /web/analyses/preview/data` with `{ "definition", …the W2 data request… }` → the W2 data answer for an
  unsaved definition (`key` of rows = `<chartId>-<objectId>-<attribute>` as in W2). Rows the user may not read answer
  `NO_PERMISSION` as in W2. Same validation as saving (`400`). Used for the live preview while editing.

### Web app

- Analysis view: "Bearbeiten" (shown with `canWrite`; with only a directory with `canCreate` the panel opens with
  "Speichern unter" only) switches to edit mode: a side panel with the tabs **Allgemein** (charts per screen, auto
  size, pies/tables per row, forced interval, limit lines, day filter), **Diagramme** (add/remove/rename/order charts
  and their settings), **Datenreihen** (rows per chart: picker, name, colour, unit, axis, chart type, bubble type,
  decimals, interval, calculation; apply a unit/colour to all rows of a chart as the CC's "for all" button). The
  chart area previews the changes via `preview/data` (debounced). Buttons: "Speichern", "Speichern unter",
  "Verwerfen", "Löschen".
- "Neue Analyse" in the navigation (when any directory has `canCreate`): name + directory, opens the new analysis in
  edit mode. After create/rename/delete the navigation reloads.
- Leaving edit mode or the page with unsaved changes asks first. Conflicts (`409`) offer reload or "Speichern unter".

## Editing, stage E4: dashboards

Create, change, copy and delete dashboards with everything the Control Center's dashboard editor edits (layout,
dashboard settings, common widget settings, data rows, the settings of all 23 widget types) and use the input
widgets. The common rules of E1 apply (server-side rights per write, `logUserAction` with `web:<action>`, `version`
required on changes → `409` with the current state, `400 version missing`, plain-text `400`/`403`; validation
`400` as JSON `{ "messages": [...] }` with all problems, as in E2/E3).

**Source editing.** The web editor works on the dashboard JSON **as the Control Center stores it** ("source"), not
on the normalised view format of W3 (the W3 reader drops keys). The server checks the source, stores it and turns
it into the W3 view format for the preview. So every key of every widget survives a web save, and what the web
writes is what the CC reads. Format (CC `ConfigManager.toJson`, `Widget.createDefaultNode`, the widgets' `toNode`):

- top level: `version` ("1.2"), `"Dash Board Color"`, `backgroundMode` (`default|repeat|stretch`), `"Snap to Grid"`,
  `"Show Grid"`, `"X Axis Grid Interval"`, `"Y Axis Grid Interval"`, `"Update Rate"`, `"Zoom Factor"` (number or
  97/98/99), `width`, `height`, `"Data Period"` (`TimeFrameFactory` id or the id of a custom period), `"Widget"`
  (array);
- widget: `uuid` (int), `WidgetType`, `title`, `tooltip`, `"Background Color"`, `"Font Color"`, `fontSize`,
  `fontWeight`, `fontPosture`, `fontUnderlined`, `"Title Position"`, `borderSize`, `borderColor`, `cornerRadius`,
  `shadow`, `layer`, `xPos`, `yPos`, `width`, `height`, `decimals`, `decimalsAuto`, `showValue`, `fixedTimeframe`,
  `forcedTimeFrame`, `dataHandler` (analysis JSON as `AnalysisHandler.toJsonNode(model, true)`, i.e. rows **with**
  `aggregationPeriod`/`manipulationMode`; `forcedInterval` = the widget's own time frame), plus the type block
  (`limit`, `percent`, `dimIncompletePeriod`, `gaugeDesign`, `linearGaugeDesign`, `BatteryDesign`, `shapeDesign`,
  `NetGraph`, `Sankey`, `"Time Frame"`, `minMax`, `arrow`, `image`, `analysisLinker`, `dashboardLinker`,
  `reportLinker`, `alarmCount`);
- colours as JavaFX `0xRRGGBBAA`; the server also accepts `#rrggbb`/`#rrggbbaa` and stores `0xRRGGBBAA`.
- Widget types (exact spelling, the 23 registered in `Widgets.java`): `Chart`, `Pie`, `Table`, `Value`,
  `String Value`, `Value Editor`, `Toggle Switch`, `Slider`, `PlusMinus`, `Gauge`, `LinearGauge`, `Battery`,
  `Shape`, `NetGraph`, `Sankey`, `Time Frame`, `Title`, `Arrow`, `Image`, `Analyse-Link`, `Dashboard-Link`,
  `Report-Link`, `Alarm Count` (check the ids against `Widgets.java`/the widgets' `WIDGET_ID`). Others → `400`
  (the CC drops unknown types on its next save).

**Storage (as `ConfigManager.saveDashboard`):** a new file sample at now in the attribute "Data Model File" of the
"Dashboard Analysis" object, named `<name with only A–Z a–z 0–9>_<yyyyMMddHHmm>.json`, pretty printed UTF-8. If two
saves fall into the same second, the second waits until the next second. Legacy widgets with a `SimpleDataHandler`
are delivered by `/source` converted to the `AnalysisHandler` format (as the W3 reader does; the CC reads both and
writes the new one on its own next save).

**Rights (as the CC's `SaveUnderDialog` / toolbar):** create = create right for "Dashboard Analysis" below a
"Dashboard Directory"; change and rename = write right on the dashboard; delete = delete right. Names unique within
the directory (`409 { "nameTaken": true, "id": … }`, overwrite offered by the web app = `PUT` on that dashboard).
**Delete moves the dashboard to the recycle bin** — in the web and, from E4 on, also in the Control Center
(`DashboardControl` delete → the CC's recycle-bin delete as used for files/objects elsewhere in the CC).

### Validation of a source (save, create, copy, preview)

- JSON object with the top-level keys above (missing ones get the values `ConfigManager.loadDashboard` falls back
  to: `version` "1.2", colour `0xf4f4f4ff`, mode `default`, `Snap to Grid`/`Show Grid` false, grid 25, update rate
  900, zoom 1.0, 1863×886, `Data Period` `P1D`, no widgets);
  `width`/`height` 100–20000; zoom > 0 and ≤ 20 or 97/98/99; grid intervals 1–1000; update rate 1–86400;
  `"Data Period"` a `TimeFrameFactory` id (`TimeFrameFactory.getAll`: the standard ids without `CUSTOM`, plus
  `LASTVALUE`) or a custom period the user may read; an unchanged stored value is always accepted.
- Widgets (at most 1000): known type; `uuid` int ≥ 0 and unique (missing or 0: the next free one is assigned); `xPos`/`yPos` finite, `width`/`height` 10–20000; `layer` int;
  colours valid; `fontSize` 1–400; `decimals` 0–20; references to other widgets (`limit.source`, `percent.source`,
  `"Time Frame".selectedWidget.id`) are uuids of the same dashboard or empty.
- Data rows (`dataHandler.chartModels[].chartData[]`): object readable by the user and of a selectable class (as
  E3) with the attribute existing; enums (`chartType`, `aggregationPeriod`, `manipulationMode`, `bubbleType`) valid.
  **Rows, link targets, alarm objects and image objects the user may not read are accepted only if the same widget
  (`uuid`) of the stored source already has them** (so saving does not drop them and the web cannot add them).
- Link targets (`analysisLinker.graphAnalysisObject`, `dashboardLinker.dashboardObject`, `reportLinker.reportObject`,
  `image.objectID`, `alarmCount.alarmObject`): objects of the right class (Analysis / Dashboard Analysis / Report /
  File / any object for alarms) the user may read (or unchanged, see above).

### Endpoints

- `GET /web/dashboards/{id}` (W3) additionally: `version` (timestamp of the latest "Data Model File" sample, ISO,
  `"none"` if never saved), `canWrite`, `canDelete`, `directoryId` (parent "Dashboard Directory" or `null`), per
  widget `canEnter` (input widgets: write right on the row's object, as E1 manual values; else `false`).
- `GET /web/dashboards/{id}/source` → `{ "version", "source": {…} }` (read right). A dashboard without file gets the
  CC's empty dashboard.
- `POST /web/dashboards/preview` with `{ "source", "id"?, "directoryId"?, …the W3 data request… }` →
  `{ "dashboard": <W3 GET format of the unsaved source>, "data": <W3 data answer> }`. Same validation (`400`); `id`
  allows the stored unreadable items of that dashboard and gives the building's workday; `directoryId` the workday
  for new dashboards. Image/background URLs of the GET format refer to `id`.
- `POST /web/dashboards?lang=de` with `{ "directoryId", "name", "source" }` → `201` GET format (+ `version`). A
  failure after creating the object deletes it again. Name: trimmed, 1–100 characters, no control characters.
- `PUT /web/dashboards/{id}?lang=de` with `{ "version", "source"?, "name"? }` → GET format. Only `name`: rename
  without a new file (version unchanged).
- `POST /web/dashboards/{id}/copy?lang=de` with `{ "directoryId", "name", "source"? }` → `201` ("Speichern unter"):
  read right on the source dashboard, create right in the target; copies the latest "Background" sample (as the CC
  does); image widgets keep referencing their File objects.
- `DELETE /web/dashboards/{id}?version=…` → `204`, recycle bin, delete right.
- `GET /web/dashboards/directories` → `[{ "id", "name", "path", "canCreate" }]` (as E3, class "Dashboard Directory").
- `PUT /web/dashboards/{id}/background` (multipart `file`, PNG/JPEG/GIF/BMP/WebP/SVG recognised by content, max
  10 MB) → `204`; writes a new "Background" sample (write right on the dashboard). `413`/`400` as E2.
- `POST /web/dashboards/{id}/images` (multipart `file`, image types as above, max 10 MB) → `201 { "objectId", "name" }`:
  creates a "File" child of the dashboard (create right) for an Image widget, as `ImageConfig` does. The dashboard
  must exist (a new dashboard is created first).
- `POST /web/dashboards/{id}/widgets/{uuid}/value` with `{ "value": number|string|boolean, "rowKey"? }` → the
  widget's data answer for that widget: input widgets (`Value Editor`, `Toggle Switch`, `Slider`, `PlusMinus`) write
  the value **as the CC widget does** (check `ValueEditWidget`, `ToggleSwitchWidget`, `SliderWidget`,
  `PlusMinusWidget`: timestamp, attribute, value type, PlusMinus = latest value ± increment computed on the server)
  into the widget's row; write right on that object (`403` otherwise); `400` for a widget that is no input widget or
  a value of the wrong type; Slider within `minMax`. Logged as `web:dashboard-value`.
- Logged actions: `web:dashboard-create`, `web:dashboard-save`, `web:dashboard-copy`, `web:dashboard-delete`,
  `web:dashboard-background`, `web:dashboard-image`, `web:dashboard-value`.

**Details settled in the implementation**

- Empty dashboard (`/source` of a dashboard without file, `POST` without `source`): as the CC's new dashboard,
  1853×876, colour `0xf4f4f4ff`, grid 25, zoom 1.0, `Data Period` `P1D`, update rate 900 (the CC's `DashboardPojo`
  starts with 10 s; 900 is the reader default and spares the server).
- `/source` normalises like the CC reader: widgets without uuid get the next free one (same order as W3, so the
  W3 keys match), legacy `SimpleDataHandler` widgets are converted (`DashboardReader.convertLegacyDataHandler`: one
  chart model, rows with aggregation/manipulation, unit, colour `0xrrggbbff`, `forcedInterval`).
- Further checks: `fontWeight` (`FontWeight` names), `fontPosture` (`REGULAR`/`ITALIC`), `"Title Position"` (`Pos`
  names or legacy `left`/`right`/`center`) — unchanged stored values are accepted; `borderSize` 0–100,
  `cornerRadius` 0–10000, texts ≤ 10000 characters, booleans, `dataHandler.type` must be `AnalysisHandler` (a
  legacy handler sent is converted), `dataHandler.forcedInterval` empty or a known time frame, row `axis` 0/1,
  `decimalDigits` −1–20. Unknown keys are kept everywhere; nothing else is normalised except colours
  (`#rrggbb`/`#rrggbbaa`/`0xrrggbb` → `0xrrggbbaa`, unchanged stored spellings kept).
- An unreadable stored row sent back is stored **as stored** (its settings cannot be changed by the web, as E3).
- `calculation: true` without `calculationId` sets it (as E3, `400` if the row is not calculated); `calculation:
  false` sets `calculationId` −1.
- File name from the object name (as the CC, not the local name); `?lang=` is only used for the note of the Value
  Editor. Copy writes the original's latest background at now (file name kept).
- Order of checks for `PUT`: `404`, `403`, `400 version missing`, validation `400`, `409` version, `409 nameTaken`.
- Uploads: `400` without file or if it is no image (by content), `413` above 10 MB. The image object is named like
  the file without extension (`ImageConfig`), answer `name` = object name.
- `…/value` (order: `404` dashboard, `404` widget, `400` no input widget / no row / `rowKey` not the first row,
  `400` missing value, `404` row not readable, `403`, `400` wrong value): the input widgets use their **first** row.
  `Toggle Switch`: `true`/`false` → Double `1`/`0`; `Slider`: number, rounded to the widget's `decimals` (HALF_UP),
  within `minMax.minimum`–`maximum` (default 0–0 as `MinMaxPojo`); `PlusMinus`: `"plus"`/`"minus"`, latest value of
  the row's attribute (none: 0) ± `minMax.Increment` (default 0.1, at most 10), kept within 0–100 (the TilesFX tile's
  default range, as the CC) and rounded. These three write a Double sample at now to `Value` of the row's object
  without note (`JEVisAttribute.buildSample(new DateTime(), value)`), no dependent reset. `Value Editor`: the CC opens
  the manual entry dialog, so it is the E1 manual entry (`POST /web/rows/{id}/values` rules: raw `Data`/`Base Data`
  only, note, plausibility `409` with warnings, `confirm`, dependents reset); optional `timestamp` (default now) and
  `confirm`. `canEnter` of a Value Editor = E1 `canEnter`. Optional `timeZone`. Answer `200` with the widget's data.
- Control Center (from E4): deleting a dashboard moves it to the recycle bin (`deleteObject(id, false)`, error dialog
  if the server refuses); a save without dashboard object reports an error instead of being skipped; a dashboard
  whose time frame was cleared is saved with `P1D`.

### Web app

- Dashboard view: "Bearbeiten" (with `canWrite`; with only a directory with `canCreate`: "Speichern unter" only)
  loads `/source` and switches to edit mode; the canvas renders the draft via `preview` (debounced; moving and
  resizing are shown immediately from the source, the preview follows).
- **Canvas:** select by click, add/remove by Ctrl/Shift+click, rubber band; move by dragging, resize by 8 handles;
  snapping to the dashboard's grid interval (Shift: a quarter of it); arrow keys move the selection by one grid step
  (with Shift by 1 px); Entf deletes; Strg+D duplicates (new uuid = max + 1, title + " #2", offset by one grid
  step); layer up/down; undo/redo of the whole source (Strg+Z, Strg+Y / Strg+Umschalt+Z, 30 steps, as the CC);
  "Widget hinzufügen" with all 23 types (CC defaults per type, placed in the visible area).
- **Side panel** with three tabs: **Dashboard** (name, width/height, background colour, mode, image upload, time
  frame, zoom, update rate, grid interval), **Widget** (for one or several selected widgets: title, tooltip,
  colours, font, title position, border, corner radius, shadow, decimals/auto, show value, position/size, layer, own
  time frame), **Daten/Typ** (data rows via the E3 picker incl. aggregation/manipulation, name, colour, unit,
  decimals, calculation; chart settings for `Chart`; the type settings of the selected widget's type).
- Buttons "Speichern", "Speichern unter", "Verwerfen", "Löschen"; "Neues Dashboard" in the navigation (name +
  directory, opens the new dashboard in edit mode — **wait until the loaded dashboard is the new one before starting
  edit mode**, the bug fixed for analyses in E3); unsaved-changes guard; `409` → reload or "Speichern unter".
- **Input widgets** in the normal view (not edit mode): with `canEnter` they can be used (enter a value, toggle,
  slide, plus/minus) and write via `…/value`; without, read-only as before.
- Phone width: editing is offered from tablet width on (≥ 900 px); below, the dashboard stays view-only with a hint.

## Recycle bin (analyses, dashboards)

Since E3/E4 deleting an analysis or dashboard (web app and Control Center) moves it to the recycle bin (`deleteTS`
set, its PARENT relationship becomes DELETED_PARENT). These endpoints are a light-weight view of the bin for the web
app; the rules are those of the generic `/objects` endpoints (`ResourceObject`), implemented in
`ResourceWebRecycleBin`. Only objects of class `Analysis` and `Dashboard Analysis` are handled (all objects: `kind=objects`,
see "Recycle bin for all objects" under E10.2).

- `GET /web/recycle?kind=analyses|dashboards&lang=de` → the readable objects of the class in the bin, newest first:
  `[{ id, name, kind, deletedAt, deletedBy, path, parentGone, canRestore, canDeleteForever }]`. `name` is the local
  name; `deletedAt` the ISO deletion time (older databases: only the day); `deletedBy` the name of the user object
  that deleted it (also when the caller may not read it, as `addDeletedByNames`), null if unknown; `path` the path of
  the original place (DELETED_PARENT) if it still exists and is readable, else null; `parentGone` = no original place
  outside the bin (it was deleted with a directory above it, or the place is gone / in the bin itself);
  `canRestore` = `canDeleteForever` = delete right. Unknown `kind` → `400`.
- `POST /web/recycle/{id}/restore?lang=de` with optional `{ "parent": <directory id> }` → `SQLDataSource.restoreObject`
  with `requireParent` (the object and the subtree deleted with it). Needs the delete right on the object (`403`);
  with `parent` the target must be a readable `Analyses Directory` / `Dashboard Directory` outside the bin (`404`)
  with create right for the class (`403`). Without `parent` and no original place → `409 { "parentGone": true }`
  (also when the database refuses with 409). Answer `200 { id, name, kind, parentId, path }` (`path` of the
  directory it is in now). Logged as `UPDATE_OBJECT restore <id>:<name>|web:recycle-restore`.
- `DELETE /web/recycle/{id}` → `204`, deletes the object and its subtree for good (`SQLDataSource.deleteObject`).
  Only for readable analyses/dashboards that are in the bin (`404` otherwise), delete right (`403`). Logged as
  `DELETE_OBJECT <id>:<name>|web:recycle-delete`.
- Errors (`400`, `403`, `404`) as text, `409` as JSON; the access control cache is reloaded after restore and delete.

### Web app

- Page `/recycle?kind=dashboards|analyses` ("Papierkorb"), linked from the header of the "Dashboards" and
  "Analysen" overviews for every logged-in user (restoring to the original place needs only the delete right, so
  the create rights cannot tell whether there is something to restore; the page has an empty state).
- Switch Dashboards / Analysen; list with name, original place ("existiert nicht mehr" / "nicht sichtbar"),
  deleted at / by. "Wiederherstellen" restores to the original place; if it is gone ("Wiederherstellen nach …", or on
  `409 parentGone`) a dialog offers the directories with `canCreate` (`GET /web/analyses/directories` or
  `/web/dashboards/directories`). "Endgültig löschen" after a red confirmation. After a change the list and the
  navigation are reloaded; the success message links to the restored item.

## Editing, stage E5: meters and equipment

Create, change and delete meters ("Measurement Instrument" classes) and equipment ("Building Equipment" and
subclasses), upload files and photos, pick the data row of a meter, and record a meter exchange — as the Control
Center's Meter Plugin (`plugin/meters`: `NewMeterDialog`, `MeterFormAttributeTab`, `MeterFormReadingsTab`,
`MetersToolbar`) and Equipment Plugin (`plugin/equipment`: `EquipmentPlugin`, `dialog/EquipmentDialog`,
`TablePlugin`) do. Base data stay as they are: their values are entered with E1. The common rules of E1 apply
(server-side rights, `logUserAction` with `web:<action>`, version → `409` with the current row, `400 version
missing`, validation `400` as JSON `{ "messages": [...] }` with all problems, as in E2–E4).

**Values are written at the time of saving** (as the Control Center): one timestamp per save for all changed
attributes; the previous values stay as history. If two saves of the same object fall into the same second, the
second waits until the next second. Numbers are entered and stored in the attribute's **input unit** (as the
Control Center's meter form and table cells, which do not convert); the read answer gives that unit per attribute.

### Reading: `GET /web/registers/{kind}` (W4.3) additionally (all additive)

- per group: `canCreate` (meters: create right for a meter class below the group's directory or plan; equipment:
  create right for the group's class below at least one allowed parent), `createTarget` (meters: id of the
  "Measurement Directory"/plan new meters go below; equipment: `null`, see create options).
- per column: `primitiveType` (`STRING, DOUBLE, LONG, BOOLEAN, FILE, PASSWORD_PBKDF2, SELECTION, MULTI_SELECTION,
  TARGET`… as the class type), `guiType` (the type's GUI type, e.g. `BASIC_TEXT_MULTI`, `BASIC_TEXT_DATE_FULL`,
  `TARGET_OBJECT`, `GPS`), `editable` (`false` for passwords, GPS and types the web does not edit — shown read-only),
  `inputUnit` (label of the type's input unit, `null` without), `required` (always `false` for now; reserved).
- per row: `canWrite`, `canDelete`, `canUpload` (write right; file attributes), `versions` `{ "<attribute>":
  "<ISO timestamp of the latest sample>" }` (all attributes of the row, also those without value: then `null`),
  `inputUnits` `{ "<attribute>": "<label>" }` where it differs from the column's (subclasses), and attributes
  without a sample appear in `values` as `null` (instead of being left out) so the editor shows them.
- The read value of a number stays the raw stored value; the column/row `inputUnit` names its unit (the `unit` of W4.3
  stays the display unit label for compatibility; the web app shows `inputUnit` next to edit fields).

### Editing an object: `PUT /web/registers/objects/{id}?lang=de`

Body `{ "fields": { "<attribute>": { "version": "<as read or null>", "value": … } } }` — only the changed
attributes. Types: STRING/TEXTAREA → string (empty = empty string sample); DOUBLE → number; LONG → integer; BOOLEAN
→ boolean; DATE (guiType `BASIC_TEXT_DATE_FULL` or DATE/DATETIME columns) → `yyyy-MM-dd`, stored as the Control
Center's meter form does (UTC midnight, check `MeterFormAttributeTab` and use the same string format; equipment
date strings as `TablePlugin`/`AttributeValueChange` do — document the chosen format); TARGET ("Online ID" and other
object targets) → `{ "id": 123, "attribute": "Value" }` stored as `"123:Value"` (the target must be readable and of
a data row class as `GET /web/rows/tree` selectable; `attribute` must exist; `null` clears). FILE attributes are
not set here (upload below). `version` per attribute: the latest sample's timestamp as read (`null` if there was
none); a different stored version → `409` with the current row (nothing written). Needs write right. Unknown or
read-only attributes → `400`. `name` (optional, top level) renames the object (write right). Answer: the row (read
format). Logged as `web:register-save`.

### Creating: `POST /web/registers/{kind}/objects?lang=de`

- meters: `{ "groupKey": "<group key>", "class": "Electricity Measurement Instrument", "name": "…", "parentId":
  null|<meter id>, "fields": {…} }` → as `NewMeterDialog`: without `parentId` the meter goes into the medium's
  "<Medium> Measurement Directory" below the group's directory/plan (created if missing, as the CC does), with
  `parentId` below that meter (must be in the same group, readable, `isAllowedUnder`). Classes:
  `GET /web/registers/meters/create-options?groupKey=…&lang=de` → `{ "classes": [{ "class", "label", "medium" }],
  "parents": [{ "id", "name" }] }` (the CC's seven medium classes the user may create there).
- equipment: `{ "class": "<group class>", "parentId": <id>, "name": "…", "fields": {…} }`; options
  `GET /web/registers/equipment/create-options?class=…&lang=de` → `{ "parents": [{ "id", "name", "path" }] }`:
  readable objects where the class is allowed under (class relationships, as `EquipmentDialog`) and the user has the
  create right, e.g. the "Equipment Register" folders.
- Create right on the target parent for the class; name trimmed, 1–100 characters, no control characters. The object
  and the given fields are written together; a failure after creating deletes the object (and a directory created by
  the request) again. `201` with the new row. Logged as `web:register-create`.

### Deleting: `DELETE /web/registers/objects/{id}?version=…`

Moves the object to the recycle bin (as the CC: `deleteObject(id, false)`); needs delete right; `version` = the row's
latest change (max of `versions`), `409` if it changed. Only meters and equipment (base data objects: `404`).
`204`. Logged as `web:register-delete`. (Restore: Control Center recycle bin; a web recycle bin for registers is
not part of E5.)

### Files and photos: `POST /web/registers/objects/{id}/files/{attribute}` (multipart `file`)

Writes a new file sample of the FILE attribute at now (as the CC's upload; the old file stays in the history); max
25 MB; file name sanitised as E2; images for "Picture"-like attributes are not restricted to images (the CC does not
restrict either) — the web app offers an image preview where `image` is true. Needs write right. `201` with
`{ "attribute", "file": name, "image": bool, "version" }`. Download stays `GET …/files/{attribute}`. Logged as
`web:register-file`.

### Meter exchange: `POST /web/registers/meters/{id}/exchange?lang=de`

Body `{ "timestamp": "<ISO, the time of the exchange>", "oldReading": number, "newReading": number, "confirm": false }`
→ as `MeterFormReadingsTab`: writes the old meter's final reading at `timestamp − 1 s` and the new meter's first
reading at `timestamp` into attribute `Value` of the meter's target row (the object of the "Online ID"; the CC always
writes `Value`, whatever attribute the Online ID names), both with the note `Meter Tausch`. Rules of E1's manual values apply to the target row (write right on it, raw Data/Base Data rows
only — `400` otherwise; plausibility warnings → `409` `{ "warnings": [...] }` unless `confirm`; dependent rows are
reset as E1 does). Not allowed in the future (`400`); both readings required and ≥ 0. `201` `{ "samples": [...] }`.
Logged as `web:meter-exchange`.

### Implementation notes (server, `ResourceWebEditRegisters`)

- **Date strings written** (both read back as the same day by W4.3's `yyyy-MM-dd`):
  - meters (`MeterFormAttributeTab.toDateTime`): midnight UTC, `2026-11-13T00:00:00.000Z`;
  - equipment (`TablePlugin`/`AttributeValueChange`: `DateTime.toString()` of midnight): midnight in the **site's**
    time zone with offset, `2026-11-13T00:00:00.000+01:00` (the CC uses the zone of the PC).
  - Other values as the CC's `JEVisSample.setValue(...).toString()`: DOUBLE `Double.toString` (`12.5`, `3.0`), LONG
    `2020`, BOOLEAN `true`/`false`, targets `<id>:<attribute>` (attribute default `Value`, as the CC's target dialog).
- **Clearing:** `value: null` (and `""` for texts/dates) writes an **empty string sample** for every type — this is
  what the CC does when a text field of the meter form is emptied (`buildSample(ts, "")`, whatever the primitive
  type). Read back as `null`.
- **Editable** (`editable` per column): STRING (text, text area, date, data row target), DOUBLE, LONG, BOOLEAN; FILE
  only via upload (PUT answers `400`). Not editable: passwords (no column), GPS, SELECTION/MULTI_SELECTION, LONG
  "Target Selector", unknown primitive types (e.g. "Conversion Factor" with primitive type 8 in the class file; the CC
  form writes nothing for it either). `primitiveType` is `UNKNOWN` for such numbers (there is no `TARGET` primitive).
  `inputUnit` per column: input unit of the first row having one (NUMBER/INTEGER columns), `inputUnits` per row only
  where it differs.
- **Targets:** readable row outside the bin of a row-picker class (`Data, Clean Data, Base Data, Math Data,
  Forecast Data, String Data`), attribute must be a type of the row's class (stored with the type's spelling).
- **Versions:** per attribute ISO (server zone) or `null`; `version: null` matches only when the attribute has no
  sample, a missing `version` key → `400 version missing`. Rows additionally carry `version` = newest of `versions`
  or `"none"` (no sample at all). `DELETE` accepts that value, the newest of `versions`, `none`, or an **empty
  `version`** when the object has no sample at all (e.g. a meter just created); empty otherwise → `400 version
  missing`; any other mismatch → `409` with the row.
- **Order of checks:** PUT `400` invalid JSON, `404`, `403`, `400 version missing`, `400 {messages}`, `400 Invalid
  version`, `409` (current row, read format, same keys as in the list). Create: `400` JSON/`groupKey`, `404` group
  (or equipment parent), `400 {messages}` (class, name, parent, fields), `403`. Exchange: `404` meter, `400` no Online
  ID, `404` row not readable, `400` row not `Data`/`Base Data`, `403` (write right on the meter **and** the row; the CC
  disables the form without write right on the meter), `400 {messages}`, `409`.
- **409 bodies:** PUT/DELETE: the current row. Exchange: `{ timestamp, oldReading, newReading, warnings: [...] }`;
  resend with `confirm: true` writes. Answer `201 { rowId, samples: [{timestamp, value, note}], warnings }`.
- **Exchange plausibility** (texts of E1, `?lang=`): for counters ("Conversion to Differential" of the clean data) an
  old reading below the last reading within 31 days before `timestamp − 1 s`; an existing sample at `timestamp − 1 s`
  or `timestamp`. (No limit check: the jump at an exchange is expected; the CC checks nothing.) The timestamp is taken
  to the second, without offset in the site's zone; in the future → `400`. Dependent rows are reset from
  `timestamp − 1 s`.
- **Meters create:** `class` one of the seven medium classes of `NewMeterDialog` (others `400`); without `parentId`
  the meter goes into the first (lowest id) readable `<Medium> Measurement Directory` directly below the group's
  directory, which is created (named like its class) if missing — needs create right for the directory class on the
  group directory, then for the meter class on the new directory. `parentId`: a readable meter of the group whose
  class allows the new class below it (`isAllowedUnder`: OK_PARENT of the class and its parent classes, with heirs).
  `fields` may be `{}` / absent; values flat (`"Serial Number": "A-1"`) or `{ "value": … }`. Create options
  `parents` carry `{ id, name, class, path }` (meters the user may create below).
- **Equipment create:** `class` = the group key (class name); `parentId` required. Allowed parent classes = the
  OK_PARENT relationships of exactly that class (as `EquipmentDialog`, not inherited) plus their heirs. Deviation: the
  CC dialog offers objects of the class itself when a class has no such relationship (e.g. "Engine"); the server
  offers no parent then (`canCreate: false`).
- **Writes:** one time stamp per save (now, seconds); if a changed attribute already has a sample in that second the
  save waits for the next second. Rename via `name` logged `UPDATE_OBJECT …|web:register-save`. Create failures delete
  the meter/equipment and a directory created by the request (`DELETE_OBJECT …|web:register-create-rollback`).
- **Not editable via E5:** base data objects (`404` on PUT/DELETE/files).
- **Rights:** delete needs the delete right on the object (the CC's toolbar checks the right on the meter plan; the
  server's generic delete checks the object).

### Web app

- Meters and equipment pages (`RegisterView`): with `canCreate` a "Neu" button per group (meters: class with medium
  icon, name, optional parent meter; equipment: parent from the create options, name); per row in the details
  "Bearbeiten" (with `canWrite`) opens an attribute form generated from the columns: text, multi-line text, number
  with the input unit, integer, yes/no, date, data row picker for targets (the E3 row picker in single-select mode),
  file fields with upload and image preview; read-only fields shown greyed. "Löschen" (with `canDelete`, confirm).
  Meters: "Zählerwechsel" (date/time, old and new reading, warnings with "Trotzdem speichern" as E1).
- Unsaved-changes guard and `409` handling as E2–E4; phone width usable (form as a full-width sheet).

## Editing, stage E8.1: meter reading

Manual meter reading in the web app (tender requirements "Erfassung von Zählerständen" 14.9, 14.13–14.15), the
counterpart of the Sun and Charge app (Android; its rules are the model: `ExpectedValues`, `Due`, `EntryValidator` in
`SunandChargeApp/shared/.../domain`). Builds on E1 (manual values: `GET /web/rows/{id}/entry`, `POST
/web/rows/{id}/values`) and E5 (meter exchange). The common rules of E1 apply (server-side rights, `logUserAction` with
`web:<action>`, `409` with warnings unless `confirm`, `400` as JSON `{ "messages": [...] }`).

### Class change: "Reading Photo"

The class "Measurement Instrument" gets the file attribute **"Reading Photo"** (`primitiveType` 3 / FILE, GUI type as
"Picture", after "Picture"; inherited by the medium classes; i18n de "Ablesefoto", en "Reading photo"). One file
sample per reading, at the timestamp of the reading (the app writes it the same way:
`POST /objects/{id}/attributes/Reading Photo/samples/files/{timestamp}`). In the registers (W4.3/E5) the column is not
visible by default and not edited by the attribute form (photos belong to readings).

### `GET /web/readings?lang=de`

The meters the user may read, grouped by site, with what the reading page needs. Only meters ("Measurement
Instrument" and subclasses) the user may read, grouped like the meter register (`GET /web/registers/meters`: one group
per "Measurement Directory", `name` = its building).

```json
{
  "today": "2026-11-13",
  "groups": [
    {
      "key": "5001", "name": "Musterwerk", "site": { "id": 1001, "name": "Musterwerk" },
      "meters": [
        {
          "id": 5101, "name": "Hauptzähler Strom", "className": "Electricity Measurement Instrument",
          "classLabel": "Stromzähler", "medium": "ELECTRICITY", "path": "Musterwerk / Messstellen",
          "serialNumber": "A-123", "meterPoint": "DE000…", "location": "Keller, Raum 0.12",
          "canPhoto": true, "canExchange": true,
          "row": {
            "id": 2001, "name": "Strom - Hauptzähler", "unit": "kWh", "counter": true, "period": "P1M",
            "mode": "DAY", "timeZone": "Europe/Berlin", "limits": { "min": 0, "max": 50000 } ,
            "canEnter": true, "canDelete": true, "decimals": 1
          },
          "due": "OVERDUE",
          "suggestedTimestamp": "2026-11-01T00:00:00.000+01:00",
          "expected": { "value": 12345.6, "low": 12100.0, "high": 12600.0 },
          "readings": [
            { "timestamp": "2026-10-01T00:00:00.000+02:00", "value": 11800.0, "note": "Manuelle Dateneingabe … – Zähler verschmutzt",
              "manual": true, "photo": true }
          ],
          "problem": null
        }
      ]
    }
  ]
}
```

- `row`: the data row of the meter's "Online ID" (attribute `Value`), as `GET /web/rows/{id}/entry` describes it
  (`counter`, `period`, `mode`, `timeZone`, `limits`, `canEnter`, `canDelete`); `decimals` = "Decimal Places" of the
  meter, else of the row, else `null`. `null` with `problem` when the meter has no Online ID (`"NO_TARGET"`), the target
  is not readable (`"NOT_READABLE"`) or is no raw Data/Base Data row (`"NOT_MANUAL"`, e.g. a row filled by a data
  source); such meters are listed but cannot be read in.
- `problem: "AUTOMATIC"` (with `row`, `readings` and `due: "NONE"`): the row is filled automatically, so the meter is
  listed but not read by hand and never due: the row is the target of a data source channel/data point ("Target",
  "Target ID") or of a calculation output, or its period is shorter than a day and none of the last readings is manual
  (e.g. 15-minute values). Not printed on the reading list.
- `readings`: the last 11 samples of the row, newest first; `manual` as in the register history (note starts with the
  manual-entry text in any language); `photo` = the meter has a "Reading Photo" sample at exactly that timestamp.
- `due` (as `Due.state` of the app): `NONE` without period (`Period` missing or zero); `DUE` without any reading;
  otherwise `next` = `suggestedTimestamp` (next period after the last reading, `PeriodHelper.getNextPeriod` as E1):
  `OK` if `next` is after now, `DUE` if `next + period` is after now, else `OVERDUE`.
- `suggestedTimestamp`: as `GET /web/rows/{id}/entry` (`null` without readings).
- `expected` (as `ExpectedValues.estimate` of the app), at `suggestedTimestamp`, or now if that is `null` or in the
  future: counters: last reading + average rate of the intervals of the last 11 readings × elapsed seconds; range from
  the lowest to the highest rate, the spread at least 20 % of the average rate, low not below the last reading;
  intervals with a decreasing value or no time are left out; `null` with fewer than 2 readings or no usable interval.
  Other rows with a period: average of the last 10 values, range min − margin … max + margin with margin = max(20 % of
  (max − min), 20 % of |average|); `null` with fewer than 2 values. Rows without period: `null`. The web app computes the
  same for another timestamp (`readings/expected.ts`, unit-tested against the same cases as the server).
- `canPhoto`: the meter's class has "Reading Photo" and the user may write the meter. `canExchange`: as the E5
  exchange (write right on the row, counter).
- Sorted by group name, then meter name. `?site=<building id>` limits to that site (optional).

### `POST /web/readings/{meterId}?lang=de`

Body `{ "timestamp": "…", "value": 12345.6, "note": "Zähler verschmutzt" | null, "confirm": false }`. Writes the
reading to the meter's row exactly as `POST /web/rows/{rowId}/values` (alignment by `mode`, plausibility warnings,
dependent rows reset, `web:value-enter` → logged here as `web:reading-enter`), with two additions:

- `note` (optional, trimmed, max 500 characters, no control characters): appended to the manual-entry note as
  `"<manual text> <now> – <note>"`, so `manual` detection and the E1 delete keep working.
- One more warning when the value is outside `expected` (computed at the aligned timestamp, before the new value):
  `"Abweichung vom Erwartungswert: 12345,6 (12.100 … 12.600)"` (de/en like the E1 texts). Not added when the counter
  warning ("smaller than the last reading") is already there.

`201` `{ "timestamp", "value", "warnings": [] }` (the warnings the user confirmed); `409` `{ "timestamp", "value",
"warnings": [...] }` without `confirm`; `404` unknown/unreadable meter; `400` meter without usable row (`problem`).

### Photos: `POST /web/readings/{meterId}/photo?timestamp=…` (multipart `file`)

Writes a file sample of "Reading Photo" at the given timestamp (the `timestamp` of the `201` answer). Images only
(JPEG, PNG, WebP, HEIC detected from the bytes, else `400`), max 15 MB; file name `Ablesung_<yyyyMMdd_HHmm>.<ext>`.
Needs write right on the meter and the attribute (`403`/`400`). `201` `{ "timestamp", "file" }`. Logged as
`web:reading-photo`. `GET /web/readings/{meterId}/photo?timestamp=…` → the image inline (same checks and headers as
`GET /web/registers/objects/{id}/files/{attribute}?inline=true`), `404` if there is none at that time.

### Web app

- New page **Betrieb → Ablesung** (`/readings`, `ReadingsView`), also in the command palette:
  - Site tabs (preselected by the site picker); filter chips "Fällig" (DUE + OVERDUE, default if any), "Alle";
    search over name, serial number, meter point, location; count of due/overdue meters in the header.
  - List (cards on phones, table on wide screens): medium icon, name, location, serial number, last reading with date,
    due badge (Überfällig red, Fällig amber, OK neutral, "Kein Turnus" grey), problem text for meters without row.
  - `?meter=<id>` opens that meter directly (for links and QR codes).
- Entry panel (side panel, full-width sheet on phones) per meter: last readings (date, value, note, photo thumbnail
  icon), expected value and range under the input (updated when the time changes), number input accepting "," and "."
  (as `EntryValidator.parseNumber`), date/time (date only for DAY/MONTH/YEAR, prefilled with `suggestedTimestamp` if it
  is not in the future, else now), note, photo ("Foto aufnehmen" with `accept="image/*" capture="environment"`, preview,
  uploaded after the reading was saved), "Speichern" → `409` warnings dialog with "Trotzdem speichern" (as E1), then the
  next due meter of the list opens ("Speichern & weiter"). "Zählerwechsel" opens the E5 exchange dialog.
- "Ableseliste drucken": print view of the filtered list (name, location, serial number, last reading and date,
  expected range, empty boxes for reading, date, initials); browser print, A4 portrait.
- Offline is not part of the web page (the app has it).

## Editing, stage E8.2: reading rounds and route sheet

Reading rounds assign meters to readers (tender requirements 14.8 "Ableseaufträge je Ableser nach Turnus" and 14.11
"PDF-Laufzettel mit Erwartungswerten und Kästchen"). A round is an object of its own; the "order" of a period is not
stored but computed from the readings. Mails (E8.3) and the app (later) build on the same objects. Rules of E1–E8.1
apply (server-side rights, `version` → `409` with the current round, `400` JSON `{ "messages": [...] }`,
`logUserAction` with `web:<action>`, deletes to the recycle bin).

### Classes (`var/classes/MeterPlugin`, i18n in `var/i18n/MeterPlugin`, icons copied from the meter classes)

- **"Reading Round Directory"** (de "Ableserunden", en "Reading rounds"): unique per parent, allowed under
  "Building" and "Organization" (as "Appointment Directory"), parent of "Reading Round".
- **"Reading Round"** (de "Ableserunde", en "Reading round"), allowed under "Reading Round Directory"; attributes:

| Attribute | Type | Meaning |
|---|---|---|
| `Enabled` | Boolean | round active (inactive rounds are listed, never due, no mails) |
| `Meters` | String (JSON array of ids) | meters in reading order |
| `Readers` | String (JSON array of ids) | users or groups (as appointment recipients) |
| `Supervisor` | String (JSON array of ids) | users or groups for the escalation (E8.3) |
| `Start Date` | String `yyyy-MM-dd` | first due date |
| `Period` | String ISO period | `P1W`, `P2W`, `P1M`, `P3M`, `P6M`, `P1Y` |
| `Lead Days` | Long | readings this many days before the due date count for it (default 3) |
| `Reminder Days` | Long | E8.3: reminder this many days after the due date (default 3) |
| `Escalation Days` | Long | E8.3: mail to the supervisor this many days after the due date (default 7) |
| `Remarks` | String | free text, printed on the route sheet |
| `Mail State` | String (JSON) | E8.3: sent mails per due date (as appointments) |

### Order of a period (computed)

`due` = the latest of `Start Date` + n × `Period` (n ≥ 0) that is not after today (site time zone); `null` before the
start date (then `nextDue` = start date). `nextDue` = `due` + `Period`. A meter of the round is **done** for `due` when
its row has a sample with a timestamp in [`due` − `Lead Days`, `nextDue`) (any sample, manual or not; automatic meters
(`AUTOMATIC` in E8.1) count as done and are marked `automatic`). The round's `state`:

- `INACTIVE` (`Enabled` false), `NOT_STARTED` (`due` null), `DONE` (all meters done),
- `OPEN` (not all done, today < `due` + `Reminder Days`), `LATE` (from `due` + `Reminder Days`),
- `ESCALATED` (from `due` + `Escalation Days`).

Details as built: `nextDue` is `Start Date` + (n + 1) × `Period` (not `due` + `Period`, so a round starting on the 31st
stays on month ends: 28.02, then 31.03); `done`, `total` and `state` are the same for every user (all meters of the
round, meters in the recycle bin left out; a meter without usable row is never done); "Lead Days" must be below the
shortest length of the period (P1W 7, P1M 28, P3M 84, P1Y 365 days).

### `GET /web/reading-rounds?lang=de` (`?site=<building id>` optional)

```json
{
  "today": "2026-11-13",
  "rounds": [
    {
      "id": 7001, "name": "Monatsablesung Musterwerk", "site": { "id": 1001, "name": "Musterwerk" },
      "directoryId": 7000, "enabled": true, "period": "P1M", "startDate": "2026-01-01",
      "leadDays": 3, "reminderDays": 3, "escalationDays": 7, "remarks": "Schlüssel beim Pförtner",
      "readers": [ { "id": 41, "name": "Max Mustermann", "kind": "USER" } ],
      "supervisor": [ { "id": 42, "name": "Energieteam", "kind": "GROUP" } ],
      "due": "2026-11-01", "nextDue": "2026-12-01", "state": "LATE", "done": 3, "total": 5,
      "meters": [
        { "id": 5101, "name": "Hauptzähler Strom", "location": "Keller", "done": true, "automatic": false,
          "last": { "timestamp": "2026-11-02T00:00:00.000+01:00", "value": 12345.6, "unit": "kWh" }, "readable": true }
      ],
      "mine": true, "canWrite": true, "canDelete": true, "version": "2026-11-10T09:00:00.000+01:00"
    }
  ]
}
```

- Only rounds the user may read. `meters`: in round order; meters the user may not read appear as
  `{ "id", "readable": false }` only (no name); deleted meters are left out. `readers`/`supervisor`: names only of
  users/groups the user may read (others `{ "id", "kind", "name": null }`).
  User names are "First Last" (else the account name), group names the object name; on change, ids already in the round
  that the user may not read may stay, new ones must be readable.
- `mine`: the user is a reader directly or by membership of a reader group.
- `version`: latest change of any attribute of the round except `Mail State` (mails of E8.3 do not invalidate an
  open editor).
- Sorted: rounds with `mine` first, then by state (ESCALATED, LATE, OPEN, NOT_STARTED, DONE, INACTIVE), then name.

### `GET /web/reading-rounds/options?site=<building id>&lang=de`

What the editor needs: `{ "canCreate": bool, "directoryId": id | null, "meters": [ { "id", "name", "location",
"medium", "automatic" } ], "people": [ { "id", "name", "kind": "USER"|"GROUP", "email": bool } ] }`. `meters`: the
readable meters of the site (as `GET /web/readings`), in register order. `people`: users and groups the user may read
(users: `email` = has an "E-Mail"). `canCreate`: create right for "Reading Round" in the site's "Reading Round
Directory", or (if there is none) create right for that directory below the building; `directoryId` = the existing
directory.

### `POST /web/reading-rounds` / `PUT /web/reading-rounds/{id}` / `DELETE /web/reading-rounds/{id}?version=…`

Body (POST also `"site": <building id>`; PUT also `"version"`): `{ "name", "enabled", "meters": [ids], "readers":
[ids], "supervisor": [ids], "startDate": "yyyy-MM-dd", "period": "P1M", "leadDays", "reminderDays", "escalationDays",
"remarks" }`. Validation (all problems in one `400`): name 1–100 characters, no control characters, unique among the
rounds of the directory; `meters` 1–500, readable meters of the site (`Measurement Instrument`), no duplicates;
`readers` ≥ 1 and `supervisor` ≥ 0 readable users/groups; `period` one of the list; days 0–60 with lead < period
length; remarks ≤ 1000. POST creates the directory below the building if missing (as E5 creates the medium directory;
deleted again if the round fails) and the round with all attributes at now; `201` with the round (list format).
PUT writes changed attributes at now (`version` → `409` with the current round), may rename; `200` with the round.
DELETE: delete right, `version`, recycle bin; `204`. Logged as `web:round-create`, `web:round-save`,
`web:round-delete`. The `Mail State` attribute is never written here.

### Route sheet: `GET /web/reading-rounds/{id}/sheet.pdf?lang=de&due=yyyy-MM-dd`

PDF (PDFBox, A4 portrait, `Content-Disposition: inline; filename="Laufzettel_<round>_<due>.pdf"`), for `due` (default
the round's current `due`, else its `nextDue`):

- Header: "Laufzettel" / "Route sheet", round name, site, due date and period, readers, remarks; printed date.
- One row per readable, not automatic meter in round order: position number, name, location, serial number,
  meter point, QR code (link `https://<host>/app/readings?meter=<id>`, host from the request's `Host`/forwarded
  headers), last reading with date, expected range (E8.1 `expected` at the due date), unit, and empty boxes
  "Zählerstand", "Datum", "Kürzel", "Bemerkung". Rows are not split across pages; page footer "Seite x von y".
- Texts de/en by `lang`. Read right on the round; meters the user may not read are left out (with a note "n Zähler
  ohne Leserecht nicht aufgeführt").

### Readings by round: `GET /web/readings?round=<id>` (E8.1, additive)

Only the round's meters, one group named after the round, meters in round order (not sorted by name); `round`:
`{ "id", "name", "due", "nextDue", "state" }` at the top level of the answer, and per meter `doneInRound` (bool).

### Web app

- Ablesung page gets a second view "Runden" next to the meter list (tabs "Zähler" | "Runden"; `?view=rounds`):
  cards/table of the rounds with state badge (Erledigt green, Offen neutral, Verspätet amber, Eskaliert red, Nicht
  gestartet / Inaktiv grey), due date, progress "3 von 5", readers; "Meine Runden" filter (default if the user has
  any). Actions: "Ablesen" (opens the meter list filtered to the round, `?round=<id>`, in round order with done marks
  and "Speichern & weiter" following the round order), "Laufzettel" (opens the PDF), "Bearbeiten", "Löschen", "Neue
  Runde".
- Round editor (side panel / full-width sheet): name, site (new rounds), active, start date, period (select with
  readable labels: wöchentlich, alle 2 Wochen, monatlich, vierteljährlich, halbjährlich, jährlich), lead/reminder/
  escalation days, readers and supervisor (searchable multi-select of people, groups marked, warning for users
  without e-mail), meters (add from the site's meters, automatic ones marked, reorder by drag and by up/down buttons,
  remove), remarks; unsaved-changes guard, `409` handling as E2–E5.

## Stage E8.3: reading round mails (order, reminder, escalation)

Tender requirements 14.10 ("E-Mail an Ableser") and 14.16 ("Überwachung, Erinnerungs-E-Mail, Eskalation an
Vorgesetzte"). Sent by the **JENotifier** service in the same cycle and with the same default "EMail Plugin" settings as
the appointment and maintenance mails (`ExporterLauncher.sendScheduledMails` → `ScheduledMailProcessor`), recorded in
the round's "Mail State" attribute so each mail goes out once per due date.

### Which mail (pure logic in JECommons, `org.jevis.commons.reading.RoundMailLogic`)

Input: the round as `GET /web/reading-rounds` lists it (`enabled`, `due`, `state`, `reminderDays`,
`escalationDays`), its mail state and today (site time zone of the round as the web service computes `due`).
No mail for `INACTIVE`, `NOT_STARTED`, `DONE` or `due` null. Otherwise, for the round's `due`:

| Kind | When | To | Content |
|---|---|---|---|
| `ORDER` | today ≥ `due` | readers | order: due date, meters with location, link, route sheet PDF attached |
| `REMINDER` | today ≥ `due` + `Reminder Days` | readers | open meters ("noch offen: 2 von 5"), link, route sheet attached |
| `ESCALATION` | today ≥ `due` + `Escalation Days` | supervisor (to), readers (cc) | open meters, readers, since when; route sheet attached |

At most one mail per round and cycle; when several kinds apply at once (e.g. a round created after its due date, or
the service was stopped), only the latest kind is sent and the earlier ones are marked as sent for that `due`, so
nobody gets three mails at once. Escalation without supervisor: not sent, marked as sent (log info). Recipients are
resolved as for appointments (`MailRecipients.resolve`, users and groups); no address → error recorded in the mail
state and tried again next cycle, as appointments do.

`MailState` (JECommons, shared with appointments) gets the field `escalationSentFor`; rounds use `dueMailSentFor`
(ORDER), `reminderSentFor` (REMINDER), `escalationSentFor` (ESCALATION), each holding the `due` date
(`yyyy-MM-dd`), plus `lastMail`, `lastMailKind`, `lastError` as appointments.

### Mail texts (`org.jevis.commons.reading.RoundMails`)

Plain text, German first, then English, as `AppointmentMails`. Subjects:
- ORDER: `Ableseauftrag / Reading order: <round> - fällig am / due on <dd.MM.yyyy>`
- REMINDER: `Erinnerung / Reminder: <round> - <open> von / of <total> Zählern offen / meters open`
- ESCALATION: `Eskalation / Escalation: <round> - seit <dd.MM.yyyy> nicht abgeschlossen / not completed`

Body: round, site, due date, period, remarks; the meters (ORDER: all readable, not automatic meters in round order
with location; REMINDER/ESCALATION: the open ones); readers (ESCALATION); link `<Web App URL>/readings?round=<id>`
if the JENotifier service object has the new optional attribute **"Web App URL"** (String, e.g.
`https://sunandcharge.app/app`; added to `var/classes/Plugins/JENotifier.json` with i18n), else no link; closing
"Diese Nachricht wurde automatisch von JEVis versendet." Attachment `Laufzettel_<round>_<due>.pdf`
(`application/pdf`) from `GET /web/reading-rounds/{id}/sheet.pdf?lang=de&due=<due>&appUrl=<Web App URL>` (`appUrl`:
optional plain http(s) address of the web app for the QR codes, since the service may reach the web service on an
internal address; without it the request address is used); if the PDF cannot be fetched the
mail is sent without it and the log says so.

### JENotifier

`ReadingRoundMailProcessor` (in the JENotifier module): reads `GET /web/reading-rounds` through the service's
`JEVisDataSourceWS` (new public methods there to GET a web resource as JSON / bytes with the existing connection and
auth), applies `RoundMailLogic`, builds the mail, sends it with the same `Sender`, writes "Mail State" of the round
object (as `ScheduledMailProcessor.writeState`). The service user needs read right on the rounds, their meters and the
people, and write right on the rounds (as for appointments). Logged per mail; a failing round never stops the others.

### Web service and web app (additive)

- `GET /web/reading-rounds`: each round additionally `mail`: `{ "lastMail": "<ISO>" | null, "lastMailKind":
  "ORDER"|"REMINDER"|"ESCALATION"|null, "lastError": "…" | null }` from "Mail State" (`version` still ignores it).
- Rounds view and editor show "Letzte Mail: Erinnerung am 05.11.2026" and a warning with the error if `lastError` is set
  (e.g. "Keine Empfänger mit E-Mail-Adresse").

## Push messages to the app (R10)

Contract in docs/PUSH.md: `PUT /web/push/token` and `DELETE /web/push/token?token=` (every user, the app registers its
FCM token), `GET /web/push/status`, and for the services (Sys Admin) `POST /web/push/send` (kinds READING_ORDER /
READING_REMINDER / READING_ESCALATION / ALARM / OUTAGE / ALARM_SUMMARY to users and groups) and
`POST /web/push/reading-summary` (daily summary for readers, once per user and day). The JENotifier pushes with the
round mails of E8.3, the JEAlarm with its alarm, outage and summary mails. Configuration `webservice.push.fcm.credentials`,
table `push_token` (migration V17). The round editor warns when a meter is also in another enabled round of the site;
saving stays allowed.

## Editing, stage E8.5: review of contradictory readings

Tender requirement 14.17 ("Widersprüchliche Stände ignorieren/korrigieren, mit Information"). User decision
(2026-11-13): a review list in the web, nothing is changed automatically. Builds on E1 (manual values, notes), E5
(meter exchange) and E8.1 (reading meters, expected values, AUTOMATIC rows).

### What is listed

For every meter of `GET /web/readings` the user may read that has a usable row and is **not** `AUTOMATIC`, the
samples of the row in the last `days` days (default 365, max 1095), each checked against the samples before it
(at most 11, as the E8.1 expectation):

- `COUNTER_DECREASE`: counter row, value lower than the previous sample, and neither of the two samples has a note
  containing "Meter Tausch" (case-insensitive; the E5/CC exchange writes it).
- `FAR_FROM_EXPECTED`: the value is outside the E8.1 `expected` range computed from the samples before it at its
  timestamp (only when an expectation exists; not added together with `COUNTER_DECREASE`).
- `LIMIT` (only when the Clean Data child has "Limits Enabled" on; a row without that attribute counts as on — the
  same rule now applies to the E1/E8.1 entry warnings): as the E1 plausibility (counter: difference to the sample one period earlier outside the first limit step
  of the Clean Data child; other rows: value outside it).

A sample is **resolved** (not listed) when the row's "Data Notes" object has a note at exactly its timestamp whose text
starts with `Ablesung geprüft` or `Reading checked` (confirmed) — ignored samples are gone from the row (see below)
and keep their note. Only samples of the last `days` days; at most 500 items, newest first.

### `GET /web/readings/review?lang=de&days=365` (`&site=<building id>` optional)

```json
{
  "items": [
    {
      "meterId": 5101, "meterName": "Hauptzähler Strom", "site": { "id": 1001, "name": "Musterwerk" },
      "row": { "id": 2001, "name": "Strom - Hauptzähler", "unit": "kWh", "counter": true, "canEnter": true,
               "canDelete": true, "canNote": true },
      "timestamp": "2026-10-01T00:00:00.000+02:00", "value": 11800.0, "note": "Manuelle Dateneingabe … – …",
      "manual": true,
      "previous": { "timestamp": "2026-09-01T00:00:00.000+02:00", "value": 12100.0 },
      "expected": { "value": 12350.0, "low": 12200.0, "high": 12500.0 },
      "issues": ["COUNTER_DECREASE"],
      "canExchange": true
    }
  ],
  "count": 1, "truncated": false
}
```

`canNote`: the user may add a note to the row (E1 `canAddNote`). `canExchange` as E8.1. The navigation (`GET
/web/navigation`) gets `modules.readingsReview` = the number of items (computed with the default `days`; the web
app shows it as an open-items badge on "Ablesung", like unconfirmed alarms).

### `POST /web/readings/review/{meterId}?lang=de`

Body `{ "timestamp": "<ISO as listed>", "action": "CONFIRM" | "IGNORE", "comment": "…" | null }`
(comment ≤ 500 characters, no control characters except line breaks).

- `CONFIRM`: writes a note at the sample's timestamp on the row (as `POST` of E1 notes, creating the "Data Notes"
  object if missing): `Ablesung geprüft: <value> <unit> ist plausibel.` + ` – <comment>` (en `Reading checked: …`
  by `lang`). Needs `canNote`. `201` `{ "timestamp", "action" }`. Logged `web:reading-review`.
- `IGNORE`: the value must not be used: deletes the sample of the row at exactly that timestamp (needs delete right
  on the row — the generic sample delete rule — else `403`; manual and imported samples alike), resets the dependent
  rows from that timestamp (as the E1 delete), and writes a note at that timestamp: `Ablesung ignoriert: <value>
  <unit> (<issues in words>)` + ` – <comment>`; the note is kept as the information about the removed value. If
  writing the note fails after the delete, the sample is written back (nothing half done). `201`.
- `404` unknown meter/sample, `400` meter without usable row or `AUTOMATIC`, `409` if the sample's value changed since
  it was listed (body `value` optional: when given and different from the stored value → `409` with the current
  item).

Correcting a value uses `POST /web/readings/{meterId}` (E8.1) with the listed timestamp and `confirm: true`; a meter
exchange uses the E5 exchange. Both make the item disappear when the corrected value is plausible.

### Implementation notes (server, `ResourceWebReadingsReview`)

- `days` outside 1–1095 or not a number → `400`. Per row the latest 2000 samples are read (one query); older samples
  of rows with more values in the window are not checked.
- A counter decrease where the sample or the one before has the "Meter Tausch" note has no issue at all (also no
  `FAR_FROM_EXPECTED`/`LIMIT`, the new meter starts low). `LIMIT` of counters needs a sample exactly one period
  earlier (E1 compares with the value itself otherwise) and is not added together with `COUNTER_DECREASE` (as E1).
- `modules.readingsReview` is `null` for users who may read more than 300 meters (too costly for the navigation; no
  badge), `0` if it cannot be computed.
- POST: order of checks `400` (body) → `404` meter → `400` row problem/`AUTOMATIC` (`{ "messages", "problem" }`) →
  `404` no numeric sample at the timestamp → `403` (`canNote`; IGNORE also delete right) → `409`. Both actions need
  `canNote`. An existing note at that timestamp is kept below the new text (`<review text>
<old text>`, tags kept),
  so the item is resolved and nothing is lost.
- IGNORE order: delete the sample → write the note → reset the dependent rows. If the note fails, its partial samples
  (or the newly created "Data Notes" object) are removed, the sample is written back with value, note and timestamp
  (logged `web:reading-review-rollback`) and the request ends with `500`; dependents are not touched.

### Web app

- Ablesung page third view **"Prüfen"** (`?view=review`, tab with the count): list (cards on phones, table on wide
  screens) of the items with meter, time, value, previous value, expected range, issues as badges ("Rücklauf",
  "Abweichung vom Erwartungswert", "Grenzwert") and the note.
- Actions per item: **Korrigieren** (opens the E8.1 reading panel for the meter with the timestamp fixed to the item's
  time and the old value shown; saves with `confirm`), **Zählerwechsel** (E5 dialog prefilled with the item's time and
  its value as the new meter's first reading; only counters with `canExchange`), **Bestätigen** (optional comment),
  **Ignorieren** (comment, confirmation "Der Wert wird aus der Datenreihe entfernt und als Notiz festgehalten").
  After an action the list reloads.
- Filter by site (site tabs as the meter view) and period (90 / 365 / 1095 days).

## Editing, stage E6.1: invoice import and delete in the web

User decisions (2026-11-16): E6 in full like the Control Center, invoices can be deleted in the web with the series
corrected, the import first. The import reuses the existing endpoints of docs/ENERGY-INVOICES.md
(`POST /JEWebService/v1/invoices/parse` and `/import`) unchanged; the web app adds the review step of the Control
Center's `InvoiceImportDialog`. Rules of E1–E8 (server-side rights, `logUserAction` `web:<action>`, `version` → `409`,
`400` JSON `{ "messages": [...] }`, deletes to the recycle bin).

### `GET /web/invoices/directories?lang=de`

The Energy Invoices Directories the user may import into, as the CC's `InvoiceImportDialog.getImportDirectories`:
readable "Energy Invoices Directory" objects without "Medium" (the top folders; medium folders are created below them
by the import) and with create right for "Energy Invoice". `[{ "id", "name", "path", "site": {id, name} | null }]`,
sorted by site, then path. The invoices list (`GET /web/invoices`) additionally answers `canImport` (the list is not
empty) and per invoice `canDelete` and `version`.

### `DELETE /web/invoices/{id}?version=…`

Moves the invoice to the recycle bin and takes its amounts out of the series of its folder (the "Energy Invoice Data"
objects `CONSUMPTION`, `NET`, `GROSS` next to it): the series sample whose note names the invoice number (notes are
`<number>` or `<number>, <number>` as the import writes them, `InvoiceImport.addSample`) is deleted when it only holds
this invoice, else reduced by the invoice's amount ("Consumption", "Net Amount", "Gross Amount"; credit notes are stored
negative, so the subtraction is the same) and the number removed from its note. All in one step: if a series write
fails, the changes already made are undone and the invoice stays; `500`. Needs delete right on the invoice and write
right on the series (`403` otherwise). `version` = latest change of the invoice's attributes (`409` with the current
invoice if different, `400` if missing). `204`. Logged `web:invoice-delete`. Afterwards the same file can be imported
again (the duplicate check ignores objects in the recycle bin).

Details as built (`ResourceWebEditInvoices`): the series sample is the one at the import timestamp (oldest "Invoice
Number" sample) whose note names the number; another sample only if it is the only one naming it (else the series is
left alone, logged); the consumption series is skipped when its unit differs from the invoice (the import did not add
it then); an invoice without number changes no series; a shared sample that cannot be reduced answers `500` with
nothing written. Removing a series sample needs write right on the series, as the import that wrote it. `400`/`403`
bodies are plain text as the other E-stage deletes. `version` is `"none"` for an invoice without samples.

### Web app

- Energy invoices page (`InvoicesView`): with `canImport` a button **"Rechnungen importieren"** opening an import
  dialog (side panel / full-width sheet on phones):
  1. folder select (preselected: the folder of the site chosen in the site picker, else the only one);
  2. drop zone + file chooser (several `*.pdf`, `*.xml`, max 20 MB each) → each file is parsed
     (`POST /JEWebService/v1/invoices/parse?directory=<id>`, one at a time, progress shown);
  3. review table (cards on phones): import checkbox, file, format, number, date, seller, period, consumption + unit,
     net, gross, medium select (Strom, Gas, Fernwärme, Sonstiges; preselected from `medium`, reasons as tooltip),
     status badge (Neu, Duplikat → link to the existing invoice, Fehler with the message), warnings. New rows are
     checked, duplicates unchecked (may be checked: the import answers `409` and the row shows "übersprungen"),
     errors disabled;
  4. "Importieren (n)" → `POST …/invoices/import?directory=<id>&medium=<code>` per checked row, one at a time,
     status per row (importiert, übersprungen, Fehler); summary; the list reloads.
- Invoice details: **"Löschen"** (with `canDelete`; confirmation "Die Rechnung wird in den Papierkorb gelegt und aus
  den Rechnungsreihen herausgerechnet."), `409` handling as E2–E5.
- Unsaved-changes guard while files are parsed or rows are chosen but not imported.
- **"Rechnung erfassen"** (R01, 2026-11-27, docs/ENERGY-INVOICES.md "Manual invoices"): side panel with folder,
  medium, supplier (+ VAT ID), number, date, billing period, meter point / market location, credit note; line items
  (description, quantity, unit kWh/MWh/m³/kW/month/day/year/piece/lump sum, unit price, net, VAT 19/7/0 %); live totals
  (net, VAT, gross, consumption from the energy lines, equal quantities counted once); optional own totals and own
  consumption; optional PDF/scan → `POST /JEWebService/v1/invoices/manual?directory=`; `409` shows "gibt es schon".
  Details show the format `MANUAL` as "Manuell erfasst".
- **Invoice check** (R03, 2026-11-27, docs/ENERGY-INVOICES.md "Invoice check"): `GET /web/invoices` and
  `GET /web/invoices/{id}` carry `check` (the stored result object, null if not checked; with `segments` `[{from, to,
  days, measured, expected}]` when a price changed in the billing period, R06) and `canCheck` (write right);
  `POST /web/invoices/{id}/check` checks again and answers the result (`404` no invoice, `403` without write right).
  The import answers (`/invoices/import`, `/invoices/manual`) carry `check` too. Web app: column "Prüfung" with
  badge, filter chips by status, section "Rechnungsprüfung" in the details with "Erneut prüfen".

## Editing, stage E6.2: contract partners, prices and governmental dues

The Control Center's tab "Enter data" of the "Accounting Plugin" in the web (user decision 2026-11-16: E6 in full like
the CC). Objects of the five groups of `GET /web/contracts` (W4.7) are created, renamed, edited and deleted; number
attributes (prices, dues) get values with a validity date like the CC's `EnterDataDialog`; the grid operator's
"Demand Charge" ranging table and the other attributes are written at now like the CC. Rules of E1–E8 (server-side
rights, `logUserAction` `web:<action>`, `version` → `409` with the current object, `400` JSON `{ "messages": [...] }`,
deletes to the recycle bin).

### Reading (`GET /web/contracts`, additive)

- per group: `canCreate` and `createTargets`: `[{ "id", "name", "path", "site" }]`, the readable directories of the
  group's directory class ("Energy Supply Directory", "Energy Metering Point Operation Directory", "Energy Grid
  Operation Directory", "Energy Contractor Directory", "Energy Governmental Dues Directory") where the user may create
  at least one of the group's classes; `classes`: `[{ "class", "label" }]` the creatable classes of the group (as the
  CC's "New" dialog: e.g. suppliers → Electricity / Gas / Community Heating Supply Contractor). Groups are also listed
  when empty if `canCreate`.
- per object: `canWrite`, `canDelete`, `version` (latest sample timestamp of all attributes and the name change is not
  tracked — rename uses the version too), `contractorClass` (the class whose objects may be chosen as `contractor`:
  supplier → "Energy Supply Contractor", metering operator → "Energy Metering Point Operation Contractor", grid
  operator → "Energy Grid Operation Contractor"; `null` for contractors and dues).
- per attribute: `editable` (false for files/passwords), `inputUnit` (label of the input unit, numbers only; values
  are entered and stored in it, as in the CC), `primitive` (`DOUBLE`, `LONG`, `STRING`), `guiType`.
- `GET /web/contracts/contractors?class=<contractor class>` → `[{ "id", "name", "path" }]` readable objects of that
  class and subclasses for the contractor select.

### Creating: `POST /web/contracts/objects?lang=de`

`{ "parentId": <one of createTargets>, "class": "<one of classes>", "name": "…" }` → as the CC "New" dialog
(`dir.buildObject(name, class)`): create right for the class in the directory; name 1–100 characters, trimmed, no
control characters, unique among the siblings (`400`). `201` with the object (read format). Logged
`web:contract-object-create`.

### Changing: `PUT /web/contracts/objects/{id}?lang=de`

`{ "version": "…", "name": "…"?, "contractor": <id> | null?, "fields": { "<attribute>": <value> } }` — only the
changed parts. Text attributes: string (empty clears). Ranging attributes: `[{ "from", "to", "value" }]` (numbers,
`from < to`, ranges sorted and not overlapping, at least one, at most 50) stored as the CC's `RangingValueEditor`:
`{"type":"RangingValuesHandler","rangingValues":[…]}`. `contractor`: a readable object of `contractorClass` (or a
subclass), stored as `"<id>"` like the CC (`buildSample(now, id)`). All written at now. Number attributes are not
changed here (prices below). Write right; `version` → `409` with the current object. `200` with the object. Logged
`web:contract-object-save`.

### Prices with validity date: `POST /web/contracts/objects/{id}/values?lang=de`

`{ "attribute": "Energy Price HT", "validFrom": "yyyy-MM-dd", "value": 0.28, "confirm": false }` → a sample of the
number attribute at `validFrom` 00:00 in the site's time zone (as the CC's `EnterDataDialog` writes the chosen time;
the cost calculation and JEDemo read prices "valid from" that time). `LONG` attributes need an integer. An existing
sample at that time → `409` `{ "warnings": ["Für 01.01.2027 gibt es schon einen Wert: 0,26 – überschreiben?"] }`
unless `confirm`. Write right. `201` `{ "timestamp", "value" }`. Logged `web:contract-value`.

`DELETE /web/contracts/objects/{id}/values?attribute=…&timestamp=<ISO as listed in the history>` removes one value of
a number or ranging attribute (delete right on the object, the generic sample delete rule); `204`, `404` if there is
none. Logged `web:contract-value-delete`.

The history endpoint (W4.7) additionally gives per sample `canDelete`.

### Deleting an object: `DELETE /web/contracts/objects/{id}?version=…&confirm=false`

Recycle bin as the CC (`deleteObject(id, false)`); delete right; `version` → `409`. Objects that contracts still use
(their id appears in the "Template File" JSON of a readable "Accounting Configuration" as a template input object, or
as `contractor` of another object): `409` `{ "usedBy": [{ "id", "name", "kind": "configuration"|"object" }] }` unless
`confirm=true`. `204`. Logged `web:contract-object-delete`.

Details as built (`ResourceWebEditContracts`): `classes` lists only classes that exist and the user may create in at
least one target; the parent must be of the group's directory class; names are unique among siblings (case-insensitive,
also on rename, objects in the recycle bin ignored); `version` is `"none"` for an object without samples and always
required for PUT/DELETE; a PUT without changes or with number attributes in `fields` answers `400`; ranging rows must
be sent sorted (a range may start where the previous ends); the value `409` also carries `timestamp` and `value`;
"used by" only counts readable objects outside the recycle bin (configurations by `selectedInputs[].objectID`).

### Web app (contracts page, `ContractsView`)

- Per group "Neu" (with `canCreate`): class (with label), directory (if several), name.
- Per object "Bearbeiten" opens a side panel (full-width sheet on phones):
  - name; contractor select (search over `GET /web/contracts/contractors`, link to the chosen contractor's details);
  - text attributes (contact data of contractors, code numbers) as text fields;
  - **prices/dues**: per number attribute the current value with unit and "gültig ab", the history (newest first,
    delete per entry with confirmation) and "Neuer Wert" (value in the input unit, valid-from date, default the
    1st of next month; overwrite warning with "Trotzdem speichern");
  - **ranging table** (grid operator "Demand Charge"): rows von / bis / Wert with add/remove, checks as the server,
    "unbegrenzt" shortcut for the last `to` (1e9 as the demo data);
  - "Löschen" with confirmation; when still used, the list of contracts using it and "Trotzdem löschen".
- Unsaved-changes guard and `409` handling as E2–E5; phone width usable.

## Editing, stage E6.3: contracts (accounting configurations)

The Control Center's tab "Configuration" of the "Accounting Plugin" (`createContractsTab`, `OutputView` input
selectors, `SaveUnderDialog`) in the web: an "Accounting Configuration" holds the contract fields, the chosen
"Result Calculation Template" and the objects bound to the template's inputs, as JSON (`SelectionTemplate`, see W4.8)
in its file attribute "Template File". The web writes the same JSON as the Control Center, so both can edit the same
contracts. Rules of E1–E8 (rights on the server, `version` → `409`, `400` `{ "messages": [...] }`, `logUserAction`
`web:<action>`, deletes to the recycle bin).

### Reading (additive)

- `GET /web/contracts`: per configuration `canWrite`, `canDelete`, `version` (timestamp of the latest "Template File"
  sample, `"none"` without), `template` `{ id, name, readable }`; top level `configurationTargets`: readable
  "Accounting Configuration Directory" objects where the user may create an "Accounting Configuration"
  (`[{ id, name, path, site }]`), `canCreateConfiguration` (not empty).
- `GET /web/contracts/configurations/{id}/edit?lang=de` → the editor model:
  `{ "id", "name", "version", "parentId", "contract": { "contractNumber", "contractType", "marketLocation",
  "contractDate", "firstRate", "periodOfNotice", "start", "end" }, "template": { id, name, readable } | null,
  "inputs": [ … as below ], "unknownKeys": ["…"] }`. Dates as `yyyy-MM-dd` (W4.7 rule), `contractType` one of
  `ELECTRICITY`, `GAS`, `COMMUNITY_HEATING` or `null`.
- `GET /web/contracts/templates?lang=de` → readable "Result Calculation Template" objects `[{ id, name, path, site }]`.
- `GET /web/contracts/templates/{templateId}/inputs?lang=de&configuration=<id>` → `inputs` for that template:
  the selectors exactly as the Control Center's input pane groups them (W4.8 `GET /web/costs/{id}`: one per input with
  `group: false`, one per `objectClass` for the grouped inputs; `key` = the input id resp. `class:<objectClass>`),
  each `{ "key", "label", "variableNames": [...], "objectClass", "filter", "options": [{ id, name, path }],
  "selected": <object id> | null }` with `options` = readable objects of exactly `objectClass` filtered like the CC
  (max 500, sorted by path and name) and `selected` taken from the given configuration's `selectedInputs` when it uses
  the same template (an object the user cannot read: `{ id, name: null }` kept in `options` with `readable: false`).

### Writing

`POST /web/contracts/configurations?lang=de` (create, body also `parentId` = one of `configurationTargets`, `name`) and
`PUT /web/contracts/configurations/{id}?lang=de` (body also `version`; optional `name` renames):
`{ "contract": { …fields… }, "templateId": <id>, "selections": { "<key>": <object id> | null } }`.

- Validation (all problems in one `400`): name as E6.2 (unique among siblings); `contractType` one of the three or
  `null`; dates `yyyy-MM-dd` or `null` (`end` not before `start`); texts ≤ 200 characters; `templateId` a readable
  template; each selection an object of the selector's `objectClass` that the user may read (an unchanged unreadable
  object may stay); every selector without a selection → warning only (the CC allows empty inputs), returned in the
  answer as `warnings`.
- The JSON is written like `AccountingPlugin`/`OutputView`: `templateSelection` = template id; `selectedInputs` = a
  copy of **every** template input (all fields of `TemplateInput` as in the template) with `objectID` set from its
  selector (`group: false` → its own key, grouped → `class:<objectClass>`); contract fields with the dates stored as
  ISO date-times at 00:00 in the site's time zone (as the CC's date pickers); `linkedOutputs` and every key the web
  does not know are kept from the current file (patch the JSON tree, as E3's `AnalysisWriter`; on create `[]`).
  A new file sample at now, file name `<name without non-alphanumerics>_<yyyyMMddHHmm>.json` (CC format).
- Create right on the directory (POST) resp. write right on the configuration (PUT); `version` → `409` with the
  current editor model. `201`/`200` with the editor model. Logged `web:contract-create` / `web:contract-save`.
- `DELETE /web/contracts/configurations/{id}?version=…` → recycle bin (the CC has no delete; delete right); `204`.
  Logged `web:contract-delete`. Templates are not deleted or edited here (TRC editing is gap 5, after J25).

Details as built (`ResourceWebEditConfigurations`, `AccountingConfigurationWriter` in JECommons): `selectedInputs` entries
are written like the CC's `AccountingTemplateHandler.toJsonNode` (8 fields: objectClass, id, attributeName,
variableName, variableType, filter, group, objectID; no FORMULA inputs); entries already in the file keep all keys and
only `objectID` changes; template inputs missing in the file are added with `objectID: -1` (as a CC save does); on a
template switch the old entries are replaced. Contract fields and selections equal to the editor model keep their
stored text/entries (an unchanged save of a complete file is the same JSON tree). `templateId` is required on POST
and PUT. File names keep Unicode letters (`<letters and digits>_<yyyyMMddHHmm>.json`, fallback
`AccountingConfiguration_…`). The inputs endpoint answers `{ templateId, inputs }`; options always contain the chosen
object (unreadable: first, `readable: false`). Checked on the local demo: an unchanged web save of "Strom - Gesamt" gives
the same cost results.

### Web app (contracts page)

- Tab **"Abrechnungen"** (configurations, already listed read-only in W4.7) gets "Neu" (with `canCreateConfiguration`:
  directory if several, name) and "Bearbeiten" (side panel / full-width sheet on phones):
  - contract fields: Vertragsnummer, Marktlokation, Energieart (Strom/Gas/Fernwärme), Vertragsdatum, erste Rate,
    Kündigungsfrist, Beginn, Ende;
  - Rechenvorlage (select of templates; changing it reloads the input selectors, keeping selections whose key
    exists in the new template, with a confirmation);
  - Eingänge: one searchable select per selector (label = variable names, class shown), "nicht zugeordnet" allowed
    with a warning badge;
  - "Kostenrechnung öffnen" (link to the cost page of the configuration, after saving);
  - "Löschen" with confirmation; unsaved-changes guard and `409` handling as E2–E6.2.

## Editing, stage E7: alarm settings

User decisions (2026-11-16): alarm configurations with their e-mail notification, and per clean data row the limit
steps and the alarm rules (static/dynamic) incl. silent/standby times as a simple schedule; delta check and gap filling
stay in the Control Center. JEAlarm (`JEAlarm/.../AlarmProcess`) and the JEDataProcessor read the same attributes as
today; the web writes them in the Control Center's formats. Rules of E1–E8 (server-side rights, `version` → `409`,
`400` `{ "messages": [...] }`, `logUserAction` `web:<action>`, deletes to the recycle bin).

### E7.1 Alarm configurations (`Alarm Configuration`, `var/classes/AlarmPlugin`)

- `GET /web/alarms/settings?lang=de` → `{ "configurations": [ … ], "targets": [ … ] }`:
  - configuration: `{ id, name, path, site, enabled, scope: "COMPLETE"|"SELECTED"|"WITHOUT_SELECTED"|"NONE",
    objects: [{ id, attribute, name, path, readable }], period: "QUARTER_HOURLY"|…|"CUSTOM"|"NONE", bindToData,
    includeLimits, disableLink, timeStamp (ISO, read-only), notification: { id, enabled, recipientUsers: [{id,name,kind}],
    recipientGroups: [...], recipients: ["a@b.de"], cc: [...], bcc: [...], subject, message, html } | null,
    canWrite, canDelete, version }` (`objects` from "Alarm Objects" `id:Attribute;…` via `TargetHelper`; notification =
    the single child of class "E-Mail Notification", `null` if none, `multipleNotifications: true` if more than one —
    JEAlarm then sends nothing, the web shows a warning and edits none);
  - `targets`: readable "Alarm Directory" objects below a building or organisation where the user may create an
    "Alarm Configuration" (`[{ id, name, path, site }]`).
- `POST /web/alarms/settings?lang=de` `{ parentId, name, … }` and `PUT /web/alarms/settings/{id}?lang=de`
  `{ version, name?, enabled?, scope?, objects?: [{ id, attribute }], period?, bindToData?, includeLimits?,
  disableLink?, notification?: { enabled, recipientUsers: [ids], recipientGroups: [ids], recipients: [mails], cc, bcc,
  subject, message, html } }`:
  - objects: readable Clean Data (or Data) rows, attribute `Value` by default, stored as `id:Value;…` like the CC
    `TargetEditor` (MULTIPLE); scope `SELECTED`/`WITHOUT_SELECTED` need at least one object (`400`);
  - period: one of the `Period` values JEAlarm accepts (`CUSTOM` only when the configuration already has a "Custom
    Schedule Object"; the web does not edit that target);
  - notification: created as child "E-Mail Notification" (name "<configuration> Benachrichtigung") when given and
    missing; recipients as the CC writes them (check `var/classes/Notifier/E-Mail Notification.json` and the CC
    `TargetEditor`/JENotifier reader for the stored format of "Recipient Users"/"Recipient Groups" and of the address
    lists); mail addresses validated; subject ≤ 200, message ≤ 5000 characters;
  - POST additionally sets "Time Stamp" to now rounded down to the period (the CC tool `CreateAlarms` uses the first
    data; the web uses now so old data is not reported at once); the parent must be one of `targets` (no directory
    creation).
  - Writes at now; rights: create right in the directory (POST), write right (PUT; the notification child needs write
    resp. create right too). `version` = latest sample over the configuration's and its notification's attributes,
    ignoring the JEAlarm outputs "Time Stamp", "Log", "Log File", "Alarm Checked".
- `DELETE /web/alarms/settings/{id}?version=…` → configuration (with its notification) to the recycle bin; `204`.
- Logged `web:alarm-config-create|save|delete`.

### E7.2 Alarm settings of a data row

`{rowId}`: a readable Clean Data row (a raw Data row is answered for its first Clean Data child, as E1).

- `GET /web/rows/{rowId}/alarm-settings?lang=de` →
  `{ row: { id, name, unit, rawId, rawName }, canWrite, version,
     limits: { enabled, steps: [ { name, min, max, substitute: "NONE"|"STATIC"|"INTERPOLATION"|"DEFAULT_VALUE"|
       "MINIMUM"|"MAXIMUM"|"MEDIAN"|"AVERAGE"|"DELETE"|"REGRESSION", defaultMin, defaultMax, … unknown keys kept } ] },
     alarms: { enabled, rules: [ { id, name, kind: "STATIC"|"DYNAMIC", limit, limitData: { id, attribute, name,
       readable } | null, operator, tolerance, silent: Schedule | null, standby: Schedule | null } ] },
     configurations: [ { id, name } ] }` — `configurations`: the alarm configurations whose scope includes the row (so
  the user sees whether alarms of this row are reported at all).
  - `Schedule` (simple form of `JsonScheduler`): `{ "simple": true, "days": ["MON",…], "from": "22:00", "to": "06:00" }`
    when the stored cron can be expressed so (weekday set + one time range, also across midnight), else
    `{ "simple": false, "text": "<stored value>" }` (read-only in the web, kept unchanged when not sent).
  - Limit steps: index 0 = step 1, index 1 = step 2 (as JEAlarm/JEDataProcessor read them); numbers as numbers or
    `null`; every other key of `JsonLimitsConfig` is passed through.
- `PUT /web/rows/{rowId}/alarm-settings?lang=de` `{ version, limits?: { enabled, steps }, alarms?: { enabled,
  rules } }`:
  - limits: 1–2 steps (`400` otherwise), `min < max` when both set, defaults required for `DEFAULT_VALUE`;
    switching on without steps writes the CC default (`LimitEditor.createDefaultConfig`); written as the CC
    `LimitEditor`/`JsonLimitsConfig.toString()` (pretty JSON array, all values as strings);
  - alarm rules: 0–10, each valid as `CleanDataAlarm` requires (STATIC: `limit` number; DYNAMIC: `limitData` readable
    row; `operator` one of `AlarmConstants.Operator`; `tolerance` number ≥ 0); ids kept, new ones numbered; schedules
    converted to the `JsonScheduler` format the CC `AlarmEditor` writes (check its cron/JSON format) — a non-simple
    stored schedule sent back unchanged stays as it was;
  - "Limits Enabled", "Limits Configuration", "Alarm Enabled", "Alarm Config" written at now (only the changed ones),
    write right on the clean data row; `version` = latest sample of these four; `409` with the current settings.
  - Logged `web:alarm-row-save`. Hint in the answer: limit changes only affect data the JEDataProcessor processes from
    now on (`reprocessHint: true`).
- `POST /web/rows/{rowId}/alarm-settings/copy` `{ targets: [rowId…], replace?: false }` (R16, 2026-11-27): the
  stored alarm rules of the row go to up to 200 target rows (raw rows resolve to their clean data row). Added after
  the target's own rules (ids kept where free, else the next free number; at most 10 rules per row) or, with
  `replace: true`, instead of them; "Alarm Enabled" switched on; limits are not copied. Per target write right on the
  clean data row. Answer `{ changed: [row], skipped: [{ id, row, reason }] }` with reasons `source`, `notFound`,
  `noWrite`, `unreadable` (stored rules not readable, only with add), `tooMany`. `400` when the row has no rules or
  the body is invalid. Logged `web:alarm-row-copy`.
- `configurations` of a row (GET above) leave out `COMPLETE` / `WITHOUT_SELECTED` configurations when an enabled
  `SELECTED` configuration checks the row (one configuration per row, docs/ALARMS-OUTAGE.md).

### Web app

- Alarms page: tab **"Einstellungen"** (besides the alarm list) with the configurations (cards/table: name, site,
  active, scope with object count, period, mail recipients count, warnings for multiple notifications); "Neu"
  (directory if several), "Bearbeiten" side panel: name, active, scope (radio with explanation), objects (E3 row
  picker, multi-select; shown for SELECTED/WITHOUT_SELECTED), period select, "auch vor Ablauf der Periode prüfen"
  (bindToData), "Grenzwerte in der Mail", "Link ausblenden", notification block (active, recipients: people
  multi-select as E8.2 + free mail addresses, cc/bcc collapsed, subject, message), "Löschen".
- Row alarm settings panel (component reused from: an alarm in the list → "Einstellungen der Datenreihe", the
  configuration editor's object list, the meter register row details and the Ablesung meter panel): limits (on/off,
  step 1 and 2 with min/max, substitute select, defaults when needed), alarm rules (add/remove; kind fester Wert /
  Vergleichsreihe with row picker; operator select with symbols; tolerance; Ruhezeit/Bereitschaft: weekdays chips +
  von/bis time, "nicht im Web bearbeitbar" for non-simple ones), list of configurations reporting this row, the
  reprocess hint after saving limits.
- Unsaved-changes guard and `409` handling as before; phone width usable.

### As built (additions and details beyond the contract above)

- **Additive fields:**
  - `GET /web/alarms/settings` also returns `people` (users and groups for the recipient picker, as E8.2);
  - configuration: `customSchedule` (the "Custom Schedule Object" target, read-only), `notification.canWrite`;
  - row settings: `configurations[].enabled`, `limits.readable` / `alarms.readable` (`false` when the stored JSON
    cannot be parsed; the web then shows the block read-only and the PUT must not send it), `rule.complete` (`false`
    for stored rules JEAlarm cannot evaluate, e.g. no operator), `schedule.timeZone`.
- **Configurations:**
  - POST defaults: enabled, scope `COMPLETE`, period `DAILY`, bindToData/includeLimits/disableLink off, no
    notification unless sent;
  - name required, ≤ 200 characters (`400`);
  - `period: "CUSTOM"` only kept, never newly chosen (the web does not edit the schedule target);
  - only a single "E-Mail Notification" child is editable (`multipleNotifications` → notification read-only);
  - mail addresses are validated only for entries that are new compared to the stored lists, so stored legacy
    entries do not block saving;
  - `version` covers the configuration and its notification, without the JEAlarm outputs.
- **Row settings:**
  - a silent/standby time across midnight (`from` > `to`) is stored as two `JsonScheduler` rules (from–23:59
    on the chosen weekdays, 00:00–to on the following days), as a `JsonScheduler` rule does not cross midnight;
    reading joins them again;
  - unchanged incomplete rules (`complete: false`) are kept as stored; new or changed rules must be complete (`400`);
  - new rule ids: `STATIC` rules "0", `DYNAMIC` rules "1" (the ids JEAlarm uses to pick the rule type), existing ids
    kept;
  - `limits.steps` empty = the limits block is not sent (the stored configuration stays);
  - a missing "Limits Enabled" / "Alarm Enabled" sample counts as off (as JEDataProcessor and JEAlarm read it); only
    a real change is written, so an unchanged PUT writes nothing and `reprocessHint` stays `false`;
  - substitution: the JEDataProcessor's `LimitsStep` fills step-2 violations with the row's gap-filling
    configuration, not with the step's `typeOfSubstituteValue`; the web reads and writes that key like the CC
    `LimitEditor` (no effect on processing today).

### Anomaly detection: rule "Erwartungswert" and expected band (tender point 10, decided 2026-12-03)

Rule semantics in docs/ALARMS-OUTAGE.md "Learned pattern".

- `GET /web/rows/{rowId}/alarm-settings`: rules carry `kind: "PATTERN"` and `pattern: { weeks, sensitivity:
  "LOW"|"MEDIUM"|"HIGH", slots, dailyPercent, excludeAcknowledged }` with the defaults filled in (`dailyPercent` 0 =
  daily check off, `slots` 0 = curve check off); other rules have `pattern: null`. A pattern rule is always `complete`.
- `PUT /web/rows/{rowId}/alarm-settings`: a rule `{ kind: "PATTERN", pattern?: {…} }`; only the sent pattern fields
  are stored (`weeks` 1–52 whole, `slots` 0–96 whole, `dailyPercent` 0–1000, `excludeAcknowledged` boolean; curve and
  daily check not both off), `400` otherwise. `limit`, `limitData`, `operator`, `average`, `noData` are dropped; `valid`,
  `silent`, `standby`, `tolerance` as for other rules (tolerance is not used). New pattern rules get id 3 if free and
  the name "Erwartungswert". Switching a pattern rule to another kind removes `pattern`.
- Alarm lists: new types `PATTERN` ("Erwartungswert (Verlauf)") and `PATTERN_DAY` ("Erwartungswert (Tagessumme)").
- `POST /web/analyses/{id}/expected` — body as `POST /web/analyses/{id}/data` plus `row` (row key) →
  `{ row, status: "OK"|"NO_DATA"|"NO_PERMISSION"|"ERROR", learning, fromRule, settings: { weeks, sensitivity },
  points: [[millis, expected, lower, upper, value], …] }` for the shown time stamps of the row (same aggregation,
  manipulation and unit as `/data`); `404` for an unknown row key. Not available for the unsaved preview. Day types
  and time of day always in the site's time zone (as JEAlarm).
  `value` is the shown value (null if none); the charts mark values above `upper` or below `lower` with a red
  point (web app and CC, added 2026-12-04).
- `GET /web/rows/{rowId}/expected?from=<ISO>&to=<ISO>&timeZone=<optional>` → the same answer for the stored values of
  one row (no aggregation), at most 93 days; read right on the row, `404` otherwise. Used by the alarm detail.

Web app:
- Row alarm settings: kind "Erwartungswert" next to fester Wert / Vergleichsreihe / Datenausfall with learning weeks,
  sensitivity (niedrig/mittel/hoch), "Verlauf prüfen" (values in a row), "Tagessumme prüfen" (± %), "Bestätigte
  Alarme nicht lernen"; explanation text; silent/standby/validity as for the others.
- Analysis: per row (legend/row menu) "Erwartungsbereich anzeigen": expected line (dashed) and band (light fill in the
  row colour) behind the values; hint "lernt noch" or "zu wenig Verlauf" when there is no band; not saved with the
  analysis (view option).
- Alarm list: for PATTERN/PATTERN_DAY alarms the detail shows the row with its band for the day of the alarm.

Control Center: alarm editor of a row gets the same kind and fields; the analysis gets "Erwartungsbereich anzeigen"
per row (row context menu / legend), computed with `ExpectedBand` through the web service data source.

## Administration, stage E10 (decided 2026-11-27)

Administration in the web app instead of the Control Center "Konfiguration": E10.0 security fixes, E10.1 users,
groups, roles and rights, E10.2 object tree and generic attribute form, E10.3 clean data and calculation settings with
recalculation, E10.4 data sources/channels and CSV import (touches the Control Center, last before J25.6), E10.5
service status. Users, groups and rights are managed per site: users with the share right "Verwalten" on a site manage
the users and groups of that site, Sys Admins everything. Recalculation deletes the dependent values from a chosen
time; JEDataProcessor and JECalc calculate them again in their next cycle (as `ResourceWebEditValues.resetDependents`).

### E10.0 security fixes (generic API, also used by the Control Center)

- **Audit of Sys Admins:** `SQLDataSource.logUserAction` wrote no `user_log` entry for Sys Admins. Now actions of
  Sys Admins who logged in interactively (access token, SSO session) are logged; their service logins (API key,
  Basic) stay unlogged because of the volume of service writes (`SQLDataSource.logsActionsOf`).
- **Granting rights:** `POST /relationships` needed only write right on both objects, so a user who could edit a group
  could give himself or others any right on it. Now (`RelationshipGrant`) a membership `MEMBER_x` (user → group) and
  a role right `ROLE_x` (role → group) need the membership `MEMBER_x` of the granting user on that group, a role
  assignment `ROLE_MEMBER` every right of the role; `403` otherwise. Sys Admins grant everything; owner, parent and
  root relationships and removing relationships are unchanged. Site managers ("Verwalten") hold all rights on their
  site groups and keep managing them.
- **Moving objects:** `POST /objects?copy=<id>` (move) also needs the delete right on the moved object (it leaves its
  old place) and writes a `user_log` entry `move <id>:<name> from <old parent> to <new parent>`.
- Moved to E10.4: driver passwords (attributes with guiType "Password", primitive STRING) are returned in plain text;
  the DataCollector needs them, the Control Center shows them readable and would write a mask back, so masking needs
  the data source forms.

### E10.1 users, groups, rights (contract)

All under `/web/admin`, Bearer token, JSON. Rights are checked on the server with the existing rules (read/write/create
on the objects, E10.0 grant rule for memberships); answers carry `canWrite`/`canDelete`/`version`, writes take
`version` (409 with the current state), every write goes to `user_log` (`web:admin-…`). "Manageable" means the caller
may write the object (Sys Admins: everything; site managers: the users and groups their "Verwalten" group owns).

- `GET /web/admin/scope`: `{sysAdmin, sites: [{id, name, className, groupDirectory, userDirectory, canManage}]}`, the
  organisations and buildings the caller can read, with the directories new users/groups go into (`null` if none
  writable); `canManage` = the caller may write the site's group directory.
- `GET /web/admin/users?q=&site=`: readable users: `{id, account, firstName, lastName, email, enabled, sysAdmin,
  mfa, directory: {id, name, site}, groups: [{id, name, rights: ["READ","WRITE","EXECUTE","CREATE","DELETE"]}],
  canWrite, version}`; `site` filters to users that are members of a group of that site or live in its user directory.
- `POST /web/admin/users` `{directory, account, firstName, lastName, email, enabled, password}`: create right in the
  directory; account unique (409 `ACCOUNT_EXISTS`); password checked like `/auth/password` (policy), stored hashed.
- `PUT /web/admin/users/{id}` `{version, firstName, lastName, email, enabled, sysAdmin}`: write right on the user;
  `sysAdmin` only by Sys Admins; nobody disables or demotes himself (400 `SELF`).
- `POST /web/admin/users/{id}/password` `{password}`: write right on the user; all sessions of the user end
  (`AuthService.setPassword`). `POST /web/admin/users/{id}/mfa-reset`: Sys Admins only (as `DELETE /auth/mfa/{id}`).
- `PUT /web/admin/users/{id}/groups` `{version, groups: [{id, rights: [...]}]}`: the wanted memberships; the server adds
  and removes `MEMBER_*` relationships for the groups the caller may write; a right the caller does not hold himself
  on a group cannot be added (E10.0, 403 `GRANT`); memberships in groups the caller may not write stay untouched and
  are reported as `unchanged`.
- `GET /web/admin/groups?q=&site=`: readable groups `{id, name, site, path, members, canWrite, canDelete, version}`;
  `POST /web/admin/groups` `{directory, name}`; `PUT /web/admin/groups/{id}` `{version, name}`; `DELETE
  /web/admin/groups/{id}` into the recycle bin, only without members (409 `HAS_MEMBERS`).
- `GET /web/admin/groups/{id}/members`: `[{user: {id, account, name}, rights}]`; `PUT` with `{version, members: [{user,
  rights}]}` like the user side.
- Sharing of a site (wizard "Zugriff einrichten", `SiteSharing`): `GET /web/admin/sites/{id}/sharing` →
  `{groups: {VIEW, EDIT, MANAGE: {id, name} | null}, users: [{id, account, name, preset}]}`; `POST
  /web/admin/sites/{id}/sharing/preview` `{assignments: {userId: "VIEW"|"EDIT"|"MANAGE"|null}, includeSubtree}` →
  the planned changes (`RightsPlan`: objects to create, relationships to add/remove, warnings); `POST …/apply` with the
  same body executes the plan with the caller's rights (each action checked like a single request; failed actions
  are listed) and logs it.
- "Who may do what": `GET /web/admin/rights?object={id}` and `?user={id}` (the existing `/permissions` views with the
  reason of each right).
- API keys (Sys Admins, interactive login): `GET/POST/DELETE /web/admin/apikeys` wrap `/auth/apikeys`.

Implementation notes (server, `ResourceWebAdmin`, logic in `WebAdmin`):

- Errors with a code answer `{code, message}` (`ACCOUNT_EXISTS`, `SELF`, `GRANT` with `group`, `user`, `rights`,
  `HAS_MEMBERS` with `members`, `PASSWORD`, `SYS_ADMIN`, `RIGHTS`); a version conflict answers 409 with the current
  state as before. `version` is an opaque hash: of a user over name fields, flags and memberships, of a group over
  name and members. `DELETE groups/{id}` takes `?version=` optionally.
- Directories in `scope` are `{id, name}`; the chosen directory is the topmost one of the site (nearest organisation
  or building) the caller may create in. The `site` filter of users and groups means "below the site".
- A membership change needs write right on the user and on the group (as `POST /relationships`). `PUT users/{id}/groups`
  answers the user (as in the list) plus `unchanged: [{id, name}]`; `PUT groups/{id}/members` answers `{group, members,
  unchanged}`; groups or users the caller cannot read are ignored. Changing one's own password here is refused
  (`SELF`, use `/auth/password`); all writes are refused for API key logins (403).
- Sharing: preview actions carry `type, category, text, object/parent` or `from/to/relType/right`, and `allowed` /
  `reason` (the same check as apply). Apply answers the actions with `done`/`error`, `done` (count) and `failed: [{action,
  text, error}]`. Objects created by the plan get the owners of their parent, so they are checked with its rights.
- `GET rights?user=` also allows users the caller may write (site managers); otherwise as `/permissions/user/{id}`.
- Navigation: `GET /web/navigation` has `admin: {users}` = Sys Admin or write right on a group or user directory.

Web app: navigation group "Verwaltung" (only with `canManage` somewhere or Sys Admin) with "Benutzer" (list, search,
site filter; side panel: data, password, MFA reset, groups with rights checkboxes), "Gruppen" (list, members),
"Freigaben" (site sharing with preview before apply), "Wer darf was?" and, for Sys Admins, "API-Schlüssel".

Delegation (user 2026-11-27): the sharing wizard (`SiteSharing`, web and Control Center) makes the "– Verwalten" group
owner of the location's group and user directories, of the wizard groups and of the users in the user directory, so
that site managers can manage them; a group created by someone who is not a Sys Admin gets its creator as member with
all five rights (E10.0: only rights one holds can be granted).

Sharing and the administration directory (2026-11-30): the "– Verwalten" group also owns the administration directory
between the location and its group/user directories, otherwise site managers cannot read the way to their groups. A
preview without any change checks that groups, directories and owners are complete and offers only what is missing.

Site managers edit the contents (user 2026-12-02, replaces the READ in "– Ansehen" of the same day): every user with
"Verwalten" on a site is also a member of the site's "– Bearbeiten" group with READ, WRITE, EXECUTE and CREATE (no
DELETE; the group is created like any preset group if missing), so managers read, change and create everything the
"Bearbeiten" group owns but delete nothing (owning the contents with "– Verwalten" would give all rights; deleting
contents stays with Sys Admins until finer roles exist). Preview actions of this membership have
`category: "MANAGER_EDIT"`; the web joins them into one line ("„user“ erhält in „… – Bearbeiten“: Lesen, Schreiben, …
– bearbeitet als Verwalter …"). `currentPresets` still reports such users as `MANAGE` (highest preset wins); the
completeness check adds the rights for current managers who lack them; a change to "Bearbeiten" keeps them, a change to
"Ansehen" or no access removes them. A READ in "– Ansehen" left from the earlier rule is removed as a normal
`MEMBERSHIP` action when the manager is part of a request; a completeness check keeps it. Contents are editable only
where the "Bearbeiten" group owns them (`includeSubtree`, default off, or new objects below owned ones). `includeSubtree` makes only "– Ansehen" and "– Bearbeiten" owners of the existing
contents, never "– Verwalten" (user 2026-12-02: otherwise managers could delete every data row). E10.0 grant rule: a site manager can grant these rights only if they hold them in
"– Bearbeiten" themselves, i.e. managers set up before this change need one apply by a Sys Admin (preview without change).
The Control Center (`SiteSharingDialog`) uses the same `SiteSharing` and behaves the same.

### E10.2 object tree and generic attribute form (contract, decided 2026-11-30)

The web counterpart of the Control Center "Konfiguration" (object tree, `ObjectEditor` with
`GenericAttributeExtension`, `CopyObjectDialog`, `NewObjectDialog`, `LocalNameDialog`). User decisions: for site
managers and Sys Admins (navigation "Verwaltung → Objekte"; the tree shows everything the caller may read, actions
follow the caller's rights); actions create, rename with local names, move, delete to the recycle bin, link and copy
**including data**; the attribute form covers **all** attribute types.

Moving in the Control Center (done first, 2026-11-30): `TreeHelper.moveObject` calls `JEVisDataSource.moveObject`
(`POST /objects?copy=`), no longer deleting and creating the parent relationship itself; the server treats a manual
`PARENT` relationship change as a move (`POST /relationships` needs the create right for the child's class below the
new parent, `DELETE` the delete right on the child; 403 otherwise).

All under `/web/admin`, Bearer token, JSON, rights checked on the server, `version` + 409 on changed objects, every
write to `user_log` (`web:admin-…`), refused for API key logins (403) like E10.1. Navigation:
`GET /web/navigation` gets `admin.objects` = Sys Admin or `canManage` on a site (E10.1 scope).

**Tree**
- `GET tree?parent=<id>` → the readable children of an object, sorted like the CC (directories first, then by local
  name): `{id, name, localName, jevisClass, classLabel, icon, isDirectory, isLink, link: {id, name, jevisClass}|null,
  origin, hasChildren, canWrite, canCreate, canDelete}` (`origin` see "Origin of rows" below). Without `parent`: the roots, i.e. readable objects whose parent is not
  readable (as the CC tree), for Sys Admins the system root.
- `GET tree/path?id=` → the ids from a root to the object (to open a deep link or a search hit).
- `GET tree/search?q=&class=&limit=` → readable objects by name, local name or id, with their path names.
- `GET classes/icons` is served by the existing `/classicons`; class labels come from `/i18n`.

**Object**
- `GET objects/{id}` → `{object: {…tree fields, localNames: {lang: name}, isPublic, parent: {id, name}}, attributes:
  [field], version, canWrite, canDelete, canCreate}`; fields in `guiPosition` order, only types of the class (deleted
  types hidden as in the CC).
- A field: `{name, label, description, primitiveType, guiType, editor, validity, value, ts, note, sampleCount,
  inputUnit, displayUnit, inputSampleRate, displaySampleRate, options, target, readOnly}`.
  - `editor` is chosen on the server like `GenericAttributeExtension.getEditor`: `text`, `textarea`, `number`
    (DOUBLE, also "Number with Unit"), `integer` (LONG, also "Target Selector" = object id with `target`), `boolean`,
    `date`, `datetime`, `time`, `period` (ISO, "valid from" date), `timezone`, `language`, `calendar`
    (`"<country>,<state>"`), `enum` (`options` from the "Enum" objects of the class), `dynamicEnum` (`options` from
    `/i18n`), `selection` / `multiSelection`, `objectTarget` / `attributeTarget` (`"<id>:<attribute>"`, several with
    `;`; `target` = resolved names), `password` (STRING "Password"), `passwordHash` (PASSWORD_PBKDF2), `file`, `html`
    (file), `gps` (file, GPX with one point → `{lat, lon, ele}`), `json` with `schema` = `gapFilling`, `limits`,
    `delta`, `alarm`, `rangingValue`, `schedule`, `webView`, `opcProtocol`, and `expression` (the attribute
    "Expression" of a Calculation, with the inputs, see below).
  - Passwords are never returned: `value` is `null` with `isSet: true|false`; a write replaces the password. Driver
    passwords stay readable for the generic API (E10.4), only this form hides them.
  - `value` is the latest sample (as the CC), files as `{fileName, size}` with a download link
    `GET objects/{id}/attributes/{name}/file?ts=`.
- `PUT objects/{id}` `{name, localNames, isPublic?, version}` → rename (the name in the user's language becomes the
  base name, as `LocalNameDialog`); `isPublic` only Sys Admins.
- `PUT objects/{id}/attributes/{name}` `{value, from?, note?, version}` → a new sample at `from` (default now, as the
  CC; `period` and every attribute with validity AT_DATE offer "gültig ab"); a sample at the same time is replaced.
  Values are validated per editor (numbers, dates, ISO periods, zone ids, JSON against its schema, targets readable by
  the caller). `POST objects/{id}/attributes/{name}/file?from=&filename=` uploads (raw bytes, 20 MB).
- `PUT objects/{id}/attributes/{name}/settings` `{inputUnit, displayUnit, inputSampleRate, displaySampleRate}` → as
  `AttributeUnitExtension`.
- `GET objects/{id}/attributes/{name}/samples?from=&until=&limit=` (newest first, default 100) → the history;
  `DELETE objects/{id}/attributes/{name}/samples?ts=` (one sample) or `?from=&until=` (range, with a confirmation in
  the UI); editing an old value = `PUT` with `from` = its time. Needs write right; deleting needs delete right on the
  object.

**Create, move, delete, link**
- `GET objects/{id}/classes` → the classes allowed below the object like `JEVisObjectWS.getAllowedChildrenClasses`
  (OK_PARENT, unique classes once, directory heirs in themselves), each `{name, label, icon, isDirectory,
  templates: [...]}` with the default class (`NewObjectDialog.getDefaultChildClass`) marked.
- `POST objects` `{parent, jevisClass, name, localNames?, count? (1–99, " 1", " 2" appended), withCleanData?,
  template?}` → the created objects. Unlike the generic API the web call enforces OK_PARENT and unique classes (400
  `CLASS_NOT_ALLOWED`). Defaults as `NewObject.createDefaultValues`: Data/Clean Data period PT15M at 1990-01-01 and
  sample rates, Data "with clean data" creates the Clean Data child, Calculation "Static Value"/"All Zero Value" 0;
  templates as `Templates` (meters, temperature, building).
- `POST objects/{id}/move` `{parent, version}` → the server move (`ds.moveObject`, rights of E10.0, OK_PARENT checked);
  recycle bin objects are restored instead (`/objects/{id}/restore`).
- `DELETE objects/{id}?version=` → to the recycle bin (subtree), the existing `/web/recycle` restores.
- `POST objects/{id}/link` `{parent, name}` → an object of class "Link" with a LINK relationship to the source (as
  `TreeHelper.buildLink`); the form of a link shows and edits the target's attributes (marked "Verknüpfung auf …").

**Copy (with data)**
- `POST objects/{id}/copy` `{parent, name?, count? (1–99), recursive, withValues, withSettings, remapTargets}` →
  starts a copy job and answers `{job}`; `GET jobs/{job}` → `{state: running|done|failed|cancelled, objects, samples,
  total, current, created: [{id, name}], errors: []}`; `DELETE jobs/{job}` cancels (created objects stay, listed).
  Jobs run on the server in the caller's rights (create below the target, read on the source), one at a time per user,
  results kept for one hour.
- What is copied (fixing the CC's gaps): the object and (with `recursive`) its subtree with names and local names,
  the attribute settings (units, sample rates) and the samples: `withValues` = the samples of the "Value" attributes
  (measured data, CC "Werte"), `withSettings` = the samples of all other attributes incl. files (configuration, CC
  "Daten"; without it only the class defaults are set — the CC ignored this option and always copied them); links stay links (a copied Link points to the same target, the CC materialised it);
  `remapTargets` (default on) rewrites targets that point into the copied subtree (calculation inputs, clean data,
  alarm targets) to the copies, like the `TreeExporter` id remap. Owners come from the new parent (as create).
- Samples are copied in chunks of 50,000 directly in SQL on the server; the job counts the total first so the web app
  shows progress. Not allowed: copying an object into its own subtree with `recursive` (400 `INTO_ITSELF`).

**Calculation expression** (`editor: expression`): `{expression, inputs: [{id, identifier, target, inputType}]}`;
the form edits the expression text with the variables `#{identifier}` (and `#{Pi}`, `#{E}`) and the inputs (add,
change target, remove = child objects of class "Input" with "Identifier", "Input Data", "Input Data Type"). The full
calculation settings with recalculation follow in E10.3.

**JSON configurations** (`editor: json`): E10.2 has a checked JSON editor (formatted, validated against the model
classes `JsonGapFillingConfig`, `JsonLimitsConfig`, `JsonDeltaConfig`, `JsonAlarmConfig`, `JsonScheduler`, ranging
value) with the current value; the dedicated clean data forms (gap filling, limits, delta) follow in E10.3.

Web app: "Verwaltung → Objekte" with the tree on the left (lazy, search, class icons, context menu Neu / Umbenennen /
Kopieren / Verknüpfen / Verschieben / Löschen, drag and drop to move with a confirmation), the form on the right
(sections by the CC order, "gültig ab" where needed, history per attribute in a side panel with delete, unit and
sample rate settings), dialogs for new object (class, name, count, template, with clean data), copy (target, name,
count, options, progress bar) and local names. Deep link `/admin/objects/<id>`.

#### As built (2026-12-02)

Server `ResourceWebObjects` / `WebObjects` (tests `WebObjectsTest`), web app `api/objects.ts`, `admin/objects.ts`,
`AdminObjectsView` and `components/objects/*`; checked against each other.

- Every endpoint takes `?lang=` (else `Accept-Language`, else `en`); the web app sends the app's locale with every
  request (`setObjectsLanguage`). It decides labels, local names and which local name a rename/create sets as base.
- `GET tree/path?id=` → `{ids: [root, …, id]}`. `GET tree/search` → tree items plus `path: [ancestor names]` (root
  first, without the object); `limit` default 50, at most 500. Search matches name, local names or the exact id.
- `GET objects/{id}` additionally has `attributesOf: {id, name}|null` (a link: the target whose attributes are listed;
  writes to `…/attributes/…` of the link go to the target). `version` is the **object** version (name, local names,
  public, parent, delete state): used by rename, move and delete (missing version on rename/move → 400; delete checks
  it when given). The 409 of these answers the current `GET objects/{id}`.
- Each field additionally has `version` (hash of its latest sample), `schema`, `isSet` (passwords). `PUT
  attributes/{name}` checks the **field** version when sent; 409 answers the current field (not the object). The web
  app sends the field's `version` and reloads the form after a failed write, keeping the input.
- Write answers (`PUT attributes`, `…/settings`, file upload, `DELETE …/samples`) are the current field.
- Values per editor (GET `value` → PUT `value`): `number` double → number or text (comma allowed); `integer` long;
  `boolean` boolean (also "true"/"1"); `date`, `datetime`, `time` the stored text, which the Control Center writes as
  a full ISO date-time (`2026-04-02T00:00:00.000+02:00`) → PUT accepts any ISO date-time (milliseconds and offset
  optional), `yyyy-MM-dd` (midnight) and `HH:mm[:ss]` (today), all in the server's zone, stored as the CC does; the
  web app sends `YYYY-MM-DD`, ISO with offset and `HH:mm[:ss]` and reads date/time from the stored text;
  `multiSelection` the stored `a;b` text (PUT also takes a list); `json` the stored text (PUT text or object,
  formatted on store); `objectTarget`/`attributeTarget` text plus `target: [{id, attribute, name, jevisClass,
  readable}]` (also `[]` for LONG target selectors, null otherwise); `options` only for `enum` and `dynamicEnum`
  (`[{value, label}]`, null else: the web app then shows a text field, for multi selections `a;b`).
- Files: `value` = `{fileName, size, url}` (`url` relative to `/web/admin`, with `ts`), `html` adds `content` (up to
  1 MB), `gps` adds `lat`, `lon`, `ele`. PUT of `gps` takes `{lat, lon, ele?}` (stored as GPX), of `html` a text;
  `file` only by upload. Upload: `POST …/file?from=&filename=` with the raw bytes (the web app always sends
  `application/octet-stream`), 20 MB (413 above), empty body 400. `GET …/file` without `ts` = the latest file.
- Settings: units in the answer are JEVis unit objects `{formula, label, prefix}`; `PUT …/settings` takes such an
  object (an unchanged unit is sent back as it came) or a **text** (a changed unit typed in the web form: becomes the
  label, the formula if it parses as a unit, else `one`); null/empty clears. Sample rates: ISO period, empty → `PT0S`.
- `GET …/samples` → `{attribute, editor, samples: [{ts, value, note}], canWrite, canDelete}`, newest first, values
  as stored text (files `{fileName, url}`, passwords null); `limit` default 100, at most 10,000.
- `GET objects/{id}/classes` → a list `[{name, label, icon, isDirectory, unique, canCreate, templates: [{id,
  label}], default}]`; templates only for "Data" (the 8 meter/temperature templates, no building template); `POST
  objects` takes `template` = the template `id`. The web app leaves out classes with `canCreate: false`.
- `POST objects` → 201 with the list of created tree items; class "User" is refused (`CLASS_NOT_ALLOWED`, users are
  created in the user administration). `POST objects/{id}/link` → 201 with the tree item of the link; `DELETE
  objects/{id}` → 204.
- Copy: `POST objects/{id}/copy` → 202 `{job}`; defaults when not sent: `recursive` false, `withValues` false,
  `withSettings` true, `remapTargets` true (the web dialog sends all four, Unterstruktur preset on). One running job
  per user (409 `JOB_RUNNING`). `GET jobs/{job}` / `DELETE jobs/{job}` → `{job, state, objects, totalObjects, samples,
  total, current, created: [{id, name, source}], errors}`: `total` = samples to copy, `current` = the **name** of the
  object being copied (null when finished). The web app shows `samples/total` (else `objects/totalObjects`) as
  progress.
- Expression: `value` = `{expression, inputs: [{id, identifier, target, targetName, inputType, canWrite}],
  unknownVariables}`; PUT takes `{expression, inputs: [{id?, identifier, target, inputType}]}` (inputs without `id`
  are created, existing inputs not listed go to the recycle bin; `inputs` omitted = unchanged) or a plain string.
  `inputType` is a `CalcInputType`: `PERIODIC`, `STATIC`, `NON_PERIODIC`, `ASYNC`.
- Error codes (400 unless noted, body `{code, message}`): `CLASS_NOT_ALLOWED`, `INTO_ITSELF`, `INVALID_VALUE` (the
  web app shows its message), `RIGHTS` (403), `SYS_ADMIN` (403, public flag), `SELF` / `PASSWORD` (user password),
  `JOB_RUNNING` (409); missing fields are plain-text 400s. The web app's `NAME`, `TARGET` and `TOO_LARGE` texts are
  client-side (TOO_LARGE also for 413).
- Navigation: `GET /web/navigation` has `admin.objects`; the web app shows "Objekte" by the same rule from `GET
  /web/admin/scope` (Sys Admin or `canManage` on a site).

#### Changes after the browser test (2026-12-02)

- `sampleCount` of a field is the database column `attribute.samplecount`, which is only a flag (1 = the attribute
  has samples, 0 = none; `AttributeTable.updateMinMaxTS`), not a count. The web app shows no count, only "Stand:
  <ts>" or "Keine Werte".
- Units: `GET units` → `[{group, label, formula, prefix}]`, the common units of the Control Center's unit chooser
  (energy Wh/kWh/MWh/GWh/kvarh/kvah/J/kWh/m², power W/kW/MW/GW/kvar/kva/W/m², volume m³/Nm³/L, flow, mass g/kg/t,
  °C/K, Pa/bar, V/A/Hz, s/min/h/d, m/km/m²/m/s, %, €, Stk, and the dimensionless entry with label `""`), each as the
  CC stores it (`JsonFactory.buildUnit`, e.g. `{"formula":"kW·h","label":"kWh","prefix":"NONE"}`). The web dialog
  offers this list (a stored unit that is not in it stays selectable) and sends the chosen entry as object.
  `PUT …/settings` stores an empty prefix as `NONE` (never `""`); a text that is a label of the list becomes that
  entry, any other text the label of a unit with prefix `NONE`. The web app never shows the prefix name and shows
  nothing for `one` / `NONEone`.
- `GET classes/{name}/icon` → the icon file of the class (png/jpg/gif from the class directory, `Cache-Control:
  private, max-age=86400`), 404 if the class has none; any logged-in user. The tree loads it once per class with the
  Bearer token (field `icon` of a tree item, for a link the target's class) and falls back to its generic icon.
- Tree items of a link whose target lies in the recycle bin have `link: {id, name, jevisClass, deleted: true}` (only
  when the caller may read the target); the form says so instead of "no attributes".
- Target fields: each `target` entry also has `parentName` (the local name of the target's readable parent).
  Expression inputs also have `targetParentName`; the expression `value` also has `inputTypes: [{value, label}]` (the
  `CalcInputType` values labelled from `/i18n`, Input → "Input Data Type", unlabelled values with their name). `enum`
  options take their labels from `/i18n` too when the type has `enums` there.
- Web app: descriptions may contain HTML (class descriptions in `/i18n`); only `p, br, ul, ol, li, b, i, em, strong,
  code` without attributes are rendered. History numbers are formatted in the locale with the "Decimal Places" of the
  object (else up to 6 decimals), the value column names the display unit. The move dialog is the confirmation (only
  drag and drop asks again); move, link and copy open the target tree at the object's parent. The actions are in the
  sticky header of the form next to the object name; the tree shows the full name (class in the tooltip).

#### Recycle bin for all objects (E10.2 addition, 2026-12-02)

`kind=objects` of the recycle bin endpoints (`ResourceWebRecycleBin` → `WebRecycleObjects`); `analyses` and
`dashboards` are unchanged. A **bin root** is an object in the bin whose PARENT (if any) is not in the bin, i.e. it
was deleted on its own (its PARENT became DELETED_PARENT); objects deleted together with it keep their PARENT to it
and are not listed separately.

- `GET /web/recycle?kind=objects&lang=de[&q=][&limit=200][&offset=0]` → `{ total, offset, limit, items }`, the
  readable bin roots, newest first (then name, id). `q` filters by name, local name (case-insensitive substring) or
  exact id; `limit` defaults to 200 (max 1000). Items: `{ id, name, kind: "objects", jevisClass, classLabel (i18n by
  lang), isDirectory, deletedAt, deletedBy, subtreeCount, parentId, path, parentGone, openAt, canRestore,
  canDeleteForever }`. `subtreeCount` = objects deleted with it (deleted descendants along PARENT); `parentId`/`path`
  = the original parent (DELETED_PARENT outside the bin) if readable, path from the top; `parentGone` = no original
  parent outside the bin; `openAt` = the original parent or, if it is in the bin, its nearest readable ancestor
  outside the bin (where the target tree opens), null if none; `canRestore` = `canDeleteForever` = delete right.
- `POST /web/recycle/{id}/restore?kind=objects&lang=de` with optional `{ "parent": id }`: only readable bin roots
  (`404` otherwise), delete right on the object (`403 RIGHTS`). Without `parent` back to the original parent, none →
  `409 { "parentGone": true }`. With `parent` the target must be readable and not in the bin (`404`), the class must
  be allowed below it (OK_PARENT with inheritance and the unique rule, as moving in the object administration; `400
  CLASS_NOT_ALLOWED`) and the caller needs the create right for the class there (`403 RIGHTS`). Restores the object
  with the subtree deleted with it (`SQLDataSource.restoreObject` with `requireParent`); owners are not changed.
  Answer `200 { id, name, kind, parentId, path }`; log `UPDATE_OBJECT restore <id>:<name>|web:recycle-restore`.
- `DELETE /web/recycle/{id}?kind=objects` → `204`, the bin root and its subtree for good
  (`SQLDataSource.deleteObject`); readable bin roots only (`404`), delete right (`403 RIGHTS`); log `DELETE_OBJECT
  <id>:<name>|web:recycle-delete`.
- Restore and delete with `kind=objects` are refused for API key logins (`403`), like the object administration.
- Web app: tab "Objekte" on `/recycle?kind=objects` for the users of the object administration (same rule as
  "Verwaltung → Objekte"); list with class icon, name (id), class, "enthält n weitere Objekte", original place,
  deleted at / by; search field (300 ms debounce), "Weitere laden" for further pages. "Wiederherstellen" (original
  place; on `409` the target dialog), "Wiederherstellen nach …" (the object tree of the move dialog, objects with
  `canCreate`, opened at `openAt`), "Endgültig löschen" after a confirmation naming the number of contained objects.
  After a restore the message links "Im Objektbaum öffnen" → `/app/admin/objects/<id>`; "Zum Papierkorb" of the
  object page opens this tab.

### E10.3 clean data and calculation settings, recalculation, bulk changes (contract, decided 2026-12-02)

User decisions 2026-12-02: dedicated forms instead of JSON text, recalculation with a preview, recalculation needs
only the **write** right (it deletes only derived values that the services produce again), bulk changes for a subtree
with a preview. All endpoints below `/web/admin/`, `?lang=` as in E10.2, every write in `user_log`. The Control
Center keeps its own behaviour.

**Derived rows.** A row is *derived* if it is of class Clean Data, Math Data or Forecast Data, or if it is the output
target of a calculation (`Output` child of a Calculation, target `"<id>:<attribute>"`, `TargetHelper`). Plain Data
rows that are not a calculation output (data source channels, manual entry, imports) are never derived; no
recalculation or dependent reset deletes their values.

#### 1. Clean data form (no API change except validation)

`GET objects/{id}` for class "Clean Data" is unchanged; the web app groups the fields of this class into sections:
- **Allgemein**: Enabled, Period, Period Alignment, Period Offset, Value is a Quantity, Conversion to Differential,
  Value Multiplier, Value Offset, Counter Overflow, Reset By Period, Reset Period.
- **Grenzwerte**: Limits Enabled + Limits Configuration (`schema: limits`).
- **Delta-Prüfung**: Delta Enabled + Delta Config (`schema: delta`).
- **Lückenfüllung**: GapFilling Enabled + Gap Filling Config (`schema: gapFilling`).
- **Alarm**: Alarm Enabled with a link to the alarm settings of the row (E7); Alarm Config / Alarm Log stay there.
- Everything else under "Weitere Eigenschaften".

The server marks **Period, Conversion to Differential and Value Multiplier** of Clean Data as `validity: AT_DATE`
(valid-from field, as the CC `TimeStampEditor`); all other attributes are written at now.

Structured editors (web app, used wherever a field has the schema; the JSON value stays the CC format):
- `limits`: array of two `JsonLimitsConfig` (step 1 = note only, step 2 = substitute via gap filling); the form edits
  `min`/`max` of both steps as numbers in the unit of "Value" and keeps all other keys unchanged. A single object is
  read as step 1.
- `gapFilling`: array of `JsonGapFillingConfig` (usually 2 entries, add/remove allowed, at most 6): `type`
  (`GapFillingType` without REGRESSION, which the processor does not handle), `boundary` shown in seconds and stored in
  ms (string), `defaultvalue` (DEFAULT_VALUE only), `referenceperiod` (DAY, WEEK, MONTH, YEAR, ALL),
  `referenceperiodcount` (1–6) and `bindtospecific` (NONE, WEEKDAY, WEEKOFYEAR, MONTHOFYEAR) for MINIMUM, MAXIMUM,
  MEDIAN, AVERAGE, DELETE.
- `delta`: one `JsonDeltaConfig`: `min`/`max` in percent and `maxConfig` as one gap filling entry.
- A "JSON" toggle shows the raw text (the E10.2 editor) for experts.

Server validation (`validateJson`, 400 `INVALID_VALUE` with the reason) additionally checks: numbers in
`min`/`max`/`defaultvalue`, `boundary` an integer >= 0, `type`/`referenceperiod`/`bindtospecific` from the lists
above, `referenceperiodcount` 1–6. Turning Limits/Delta/GapFilling Enabled on while the config has no sample writes
the CC default config (`createDefaultConfig`) in the same request.

#### 2. Calculation form

`GET objects/{id}` of class "Calculation" additionally has
`calculation: {output: {id, attribute, name, path, className}|null, outputs: n, canWrite}` (the first `Output` child;
`outputs` > 1 is shown as a hint, the web edits only the first, as the CC).
- `PUT objects/{id}/calculation/output` `{target: "<id>[:<attribute>]", version}` sets the target of the first
  Output child (creates it, named `NameFormatter.createVariableName(target)`, when missing; attribute default "Value";
  the target must be a Data row the caller can write). `{createIn: <dir id>}` instead of `target` creates a Data row
  named after the calculation (with Clean Data, period of the inputs) below that directory and uses it (CC
  `FormulaBox`). Needs write on the calculation and create below the Output's parent; answers the new `GET objects/{id}`.
- The form shows Enabled, Expression with inputs (E10.2), Output (with "Auswählen"), Static Value, All Zero Value
  and the remaining attributes.

#### 3. Progress ("Stand")

`GET objects/{id}` for Data, Clean Data, Math Data, Forecast Data and Calculation additionally has
`progress: {last: <ts of the last "Value" sample; for a calculation of its output target>|null, raw: <ts of the last
raw sample of the parent Data; Clean Data only>|null}`. The form shows "Letzter Wert: …" and, for Clean Data,
"Rohdaten bis: …", so a user sees whether a recalculation has finished.

#### 4. Recalculation

- `POST objects/{id}/recalculate/preview` `{from: <ISO date-time>|null}` (`null` = all values) answers
  `{from, rows: [{id, name, path, className, role: CLEAN|MATH|FORECAST|CALC_OUTPUT, samples, first, last, allowed,
  reason}], calculations: [{id, name, enabled}]}`.
  - Start object Data: its derived dependents; Clean/Math/Forecast Data: itself and its dependents; Calculation: its
    output target(s) and their dependents; a directory is not allowed (400, use bulk changes).
  - Dependents as `resetDependents` (`CommonMethods.getAllDependentObjects` with the calculation map, chains
    included), filtered to derived rows, readable and not in the recycle bin.
  - `samples` = values of "Value" from `from` (or all); rows without values in the range are listed with 0.
  - `allowed` = write right on the row; else `reason: NO_RIGHT` (the row is skipped on apply).
- `POST objects/{id}/recalculate` `{from}` answers `{rows: n, samples: n, failed: [{id, name, error}]}`. Deletes the
  "Value" samples of the allowed rows from `from` (all when null) and, for Math/Forecast Data, trims the "Last Run"
  samples after `from` (as `CommonMethods.deleteAllSamples`). JEDataProcessor and JECalc continue from the last
  remaining value in their next cycle (`CleanDataObject.getFirstDate`, `CalcJobFactory.getStartTimeFromOutputs`).
  Rows are deleted from the end of the chain to the start (outputs of later calculations first) so a service run at
  the same moment does not keep stale values; `user_log` action `web:admin-recalculate` per row with from and count.
- The same rule now applies to the automatic dependent reset after manual values, value deletes, the reading review
  and meter exchanges (`ResourceWebEditValues.resetDependents`): derived rows with **write** right (before: delete
  right), plain Data rows never.
- `DELETE objects/{id}/attributes/Value/samples?from=&until=&dependents=true` (history "Zeitraum löschen") also resets
  the derived dependents from `from` after the delete; the answer gets `dependents: {rows, samples}`.

#### 5. Bulk changes for a subtree

- `POST objects/{id}/bulk/preview` and `POST objects/{id}/bulk` with `{action, options}`; the preview answers
  `{action, objects: [{id, name, path, className, classLabel, before, after, allowed, reason}], count, allowedCount}`, the apply
  `{changed, failed: [{id, name, error}]}`. Affected = the object itself and all descendants (not in the recycle bin)
  of the classes of the action, at most 5,000 (else 400 `TOO_MANY`); `allowed` = write right. `user_log` per object.
- Actions (as the CC expert menu "Rekursiv", `TreeHelper`/`DataMethods`):
  - `limits` (Clean Data): `{mode: "manual", step1Min, step1Max, step2Min, step2Max}` or `{mode: "auto", from, until,
    minZero (default true), toleranceMin (% default 0), toleranceMax (% default 15)}` (auto: per row from MIN/MAX of
    "Value" in the range, as `setAutoLimits`); writes Limits Enabled = true and Limits Configuration at now.
  - `gapFilling` (Clean Data): `{config: [JsonGapFillingConfig]}`; writes GapFilling Enabled = true and the config.
  - `multiplier` (Clean Data): `{multiplier?, differential?, validFrom}`; writes Value Multiplier / Conversion to
    Differential at `validFrom` (a sample at exactly that time is replaced).
  - `unitPeriod` (Data, Clean Data, Base Data, Math Data, String Data): `{unit?, period?, validFrom}`; unit = input and
    display unit of "Value"; period = the "Period" attribute at `validFrom` (replacing a sample at that time) and the
    sample rates of "Value".
  - `enabled` (all classes with an "Enabled" attribute, optionally one class `className`): `{enabled, className?}`;
    writes Enabled at now.
- A bulk change does not recalculate; the result hint offers "Neu berechnen" for the start object where it applies.

#### Web app

Form head of Data, Clean Data, Math Data, Forecast Data and Calculation: **Neu berechnen …** (dialog: "Ab" date/time
or "Alle Werte", preview table with rows, values and skipped rows, "Ausführen"). Directories and other objects with
children: **Massenänderung …** (choose the action, its form, preview with before → after, "Übernehmen"). History
"Zeitraum löschen" gets the checkbox "Abhängige Datenreihen neu berechnen" (on by default for "Value").

#### As built (E10.3 server)

Server `WebDataSettings` (calculation block and output, progress, recalculation, bulk changes), `WebDerived` (derived
rows, dependents, delete order; shared by the object administration and `ResourceWebEditValues.resetDependents`),
`WebObjects` (validation, default configs, valid-from, `dependents=true`), endpoints in `ResourceWebObjects`; tests
`WebDataSettingsTest`. JECommons: `SampleTable.getStats` (count, first/last time stamp, min/max in one query).

- Validity: Period, Conversion to Differential and Value Multiplier of class "Clean Data" are `AT_DATE`.
- Validation: `type`, `referenceperiod`, `bindtospecific` are compared case-insensitively ("Interpolation", "DEFAULT
  VALUE" are accepted, as stored by older configs); empty values and `NONE` are allowed. The number of gap filling
  entries is not limited on the server. A single limits object is accepted (step 1).
- Enabling: the default config is written at the same `from` as the "… Enabled" sample; step names are
  `newobject.title1/2` in the request language ("Stufe 1", "Level 1").
- `calculation.output` of an unreadable target: `{id, attribute, name: null, path: [], className: null}`. `path` here
  and in the recalculation and bulk rows is the list of the readable ancestors' local names (root first, without the
  object), as in `tree/search`.
- `PUT …/calculation/output`: `version` is optional (checked when sent, 409 answers `GET objects/{id}`). Errors:
  `INVALID_VALUE` (not a calculation, target not readable, not a data row, unknown attribute), `RIGHTS` (write on the
  calculation, the existing Output or the target; create for a new Output or the new Data row), `CLASS_NOT_ALLOWED`
  (`createIn` not a "Data Directory" or heir), plain 400 if neither `target` nor `createIn`. The Output is renamed to
  the variable name of the target (`NameFormatter.formatVariableText`, Clean Data → its data row). `createIn`: Data
  named like the calculation (with its local names), Clean Data child, period = the "Period" of the first input
  target that has one, else PT15M.
- Recalculation: a Data row that is itself a calculation output is recalculated with itself (it is derived); Base
  Data and String Data are treated like Data; every other non-data class answers 400 `NOT_RECALCULABLE` (also
  directories). The preview lists the rows from the start of the chain to its end (`samples` a number, `first`/`last`
  ISO or null); `calculations` are those whose outputs are among the rows. The apply skips rows without write right
  (they are not in `failed`); `rows` = reset rows. `user_log`: `DELETE_SAMPLE <id>:Value|<from or "all"> -> <last
  ts>|<count>|web:admin-recalculate` per row, the "Last Run" trim separately with the same action. Calculations with
  several outputs: all outputs count as derived and as dependents.
- `DELETE …/samples?dependents=true` works for any attribute (the web app uses it for "Value"); the derived dependents
  with write right are reset from `from` (or `ts`) on like a recalculation (incl. "Last Run"), log action
  `web:admin-object-samples-reset`.
- `resetDependents` of E1/E8: `WebEdit.Store.dependents` now returns the derived dependents in delete order
  (`WebDerived` on the objects of the request, no more `LocalDataSource`); write right per row.
- Bulk: `before`/`after` are display texts: limits `[off] 1: <min> … <max> | 2: <min> … <max>` (`-` = empty), gap
  filling `[off] TYPE ≤ <seconds> s; …`, `multiplier <x>, differential <true|false>`, `unit <label>, period <ISO>`,
  enabled `true`/`false`/`-`. `reason` is `NO_RIGHT` or `NO_VALUES` (auto limits without values in the range).
  - `limits` manual: a step field that is left out keeps its current value, `null`/`""` clears it; the other keys of
    existing entries are kept. Auto: step 2 as the CC defaults (factor 2 on min/max, then the tolerances).
  - `multiplier`: `validFrom` required, at least one of `multiplier`/`differential`. `unitPeriod`: `unit` like `PUT
    …/settings` (entry of `GET units` or text); `validFrom` required with `period`; `period` also sets both sample
    rates of "Value". `enabled`: `className` `"All"` or empty = every class.
  - Apply: objects without write right or without values are reported in `failed` (`error` = the reason). The preview
    is allowed for API keys, the apply (like the recalculation) is refused (403). `user_log` action
    `web:admin-bulk-<action>` per written sample (`UPDATE_ATTRIBUTE` for the units).

### E10.4 data sources, channels and CSV import (contract, decided 2026-12-03)

User decisions 2026-12-03:
1. A "Datenquellen" page with the state of every data source and "Jetzt abrufen".
2. The channel ↔ data row mapping with target editing and "Neuer Kanal mit Datenreihe".
3. A CSV/XLSX import in the browser with a preview. If a value already exists at the same time, the user chooses in
   the preview between "Vorhandene behalten" (default) and "Überschreiben".

OPC UA/Loytec node browsing comes later.

General rules:
- All endpoints are below `/web/admin/`, with `?lang=` as in E10.2.
- Every write goes to `user_log` (`ACTION_PREFIX` as in E10.2/E10.3).
- Driver passwords stay readable in the old REST v1 API, because the DataCollector and the CC need them. The web API
  masks them already (E10.2).

**Terms.**
- *Data source*: an object whose class inherits from `Data Source` (`DataCollectorTypes.DataSource`). It usually lies
  below a "Data Source Directory", but it counts anywhere the user can read it.
- *Target object*: an object below a data source that has an attribute `Target`, `Target ID` or `Target Id`.
  - These are channels such as OPC UA, Loytec, DWD, SQL, JEVis, RevPi, VIDA350 and ECP channels, and parser data
    points such as CSV, XLSX, XML, JSON, MSCONS and SQL data points.
  - The target value is `"<id>[:<attribute>]"`; several targets are joined with `;` (`TargetHelper`). A missing
    attribute means `Value`.
- *Channel*: an object of a class inheriting from `Channel`. It carries `Last Readout` (a string date). A data point
  uses the `Last Readout` of its nearest channel ancestor.

#### 1. Data source overview

`GET datasources?site=<id>` lists the data sources. `site` is optional; without it the answer has all readable data
sources. Answer:

```
{sources: [{id, name, className, classLabel, path, enabled, manualTrigger, cycleMs, timezone, lastRun,
  lastRunState, lastRunMessage, nextRun, latestReportedHours, channels: {total, overdue, withoutTarget},
  canWrite}]}
```

- `lastRun` is the timestamp of the latest `Last Run` sample.
- Its note has one of these forms: `"OK | next: <ts>"`, `"ERROR: <msg> | next: <ts>"` or `"IDLE: <ts>"`. From it come:
  - `lastRunState`: `OK`, `ERROR`, `IDLE` or `null`;
  - `lastRunMessage`: the text after `ERROR: `;
  - `nextRun`: ISO, parsed leniently; `null` if it cannot be parsed.
- A channel is *overdue* if `latestReportedHours > 0` and its `Last Readout` is missing or older than now minus that
  many hours.
- `withoutTarget` counts target objects that have no target.
- The list is sorted by site path, then name. Only readable sources are listed.

`GET datasources/{id}` returns the source as above plus a list of all target objects below it, in tree order:

```
targets: [{id, name, className, classLabel, channel: {id, name} | null, path, lastReadout, overdue,
  targets: [{id, attribute, name, path, className, missing}], canWrite}]
```

- `path` holds the names from the source to the object, excluding the source.
- `missing: true` means the target object does not exist or is not readable. Then only the id is given.

`POST datasources/{id}/trigger` writes `Manual Trigger = true` at now.
- It needs the write right on the source and is logged in `user_log`.
- Answer: `{manualTrigger: true}`.
- The DataCollector picks the trigger up in its next cycle, also when the source is disabled.

Enabling and disabling a source uses the generic `PUT objects/{id}/attributes/Enabled`.

DataCollector fix (same stage): when a source is due anyway **and** `Manual Trigger` is true, the trigger is now
reset after the run as well. Today it stays true, and the source runs again on the next cycle.

A triggered run before the source is due is an extra run (user 2026-12-03): it does not move the regular schedule.
The collector keeps the time of the last regular run for the cycle, and the "Last Run" note of the extra run gives the
next regular run (`OK | next: <last regular run + cycle>`), so `nextRun` in the web stays the same. After a collector
restart the first run of each source counts as regular, as before.

#### 2. Channel ↔ data row mapping

**Target editing.** Use the generic `PUT objects/{id}/attributes/<Target|Target ID|Target Id>` (E10.2, target editor).

**Source of a data row.** `GET objects/{id}` for Data and String Data adds:

```
sources: [{id, name, className, classLabel, dataSource: {id, name} | null, attribute}]
```

- The list holds every readable target object whose latest target value references this object, through any
  attribute.
- The server finds them with SQL over the latest samples of the three target attributes, with
  `ChannelTools.getTargetAndChannel` as the model.
- The list is empty when there is no source.

**New target object with data row.** `POST objects/{parent}/target-object` with:

```
{className, name, attributes: {<name>: <value>, …}, row: {parent, name, unit?, period?, cleanData: true}}
```

- `parent` is a source, a channel directory, a channel or a data point directory.
- `className` must be a class allowed below `parent` (E10.2 `classes`) and must have a target attribute.
- The server:
  1. creates the target object with the given attributes, validated like `PUT attributes` (passwords are not allowed
     here);
  2. creates the data row (class `Data`) below `row.parent`:
     - `unit` becomes the input and display unit of `Value`;
     - `period` is an ISO period, written to `Period` and to the sample rates;
     - with `cleanData` it gets a "Clean Data" child, as E10.2 "Mit bereinigten Daten";
  3. sets the target to `"<row>:Value"`.
- Rights: the create right below `parent` and below `row.parent`.
- All or nothing: on an error the server deletes the objects it has already created.
- Answer: `{object: {id, name}, row: {id, name}, clean: {id} | null}`.

#### 3. CSV/XLSX import

The server parses the file: CSV with the JDK, XLSX with POI, as the CC `CSVImportDialog`. The browser uploads the file
once and then sends only settings.

**Upload.** `POST import/files` takes a multipart `file` of at most 20 MB, type `.csv`, `.txt` or `.xlsx`. Answer:

```
{token, fileName, sheets?: [names],
 detected: {charset, delimiter, quote, headerRows, decimalSeparator,
            columns: [{index, header, kind: DATETIME|DATE|TIME|NUMBER|TEXT|EMPTY, format?}]},
 rows: [[cells as text], …]}
```

- `rows` holds the first 50 rows after `headerRows`, raw.
- The token is bound to the user and expires after 60 minutes. Files are kept in memory, at most 5 per user.

**Preview and import.** `POST import/preview` and `POST import` take the same body:

```
{token, sheet?, charset?, delimiter, quote, headerRows, decimalSeparator: "." | ",", thousandSeparator?,
 timezone: "Europe/Berlin",
 timestamp: {dateTime: {column, format}} | {date: {column, format}, time: {column, format}},
 columns: [{column, target: "<id>:<attribute>"}],
 conflict: "keep" | "overwrite", recalculate: false, note?}
```

Parsing rules:
- `format` uses Java `DateTimeFormatter` patterns, e.g. `dd.MM.yyyy HH:mm`. An ISO timestamp is accepted with
  `format: "ISO"`.
- Times without an offset are read in `timezone`. DST gaps and overlaps are handled as in the CC (earlier offset).
- Each value column needs a target attribute of a readable object with a numeric or string primitive type.
- Numbers are parsed with the given separators. Empty cells are skipped; other cells that cannot be parsed are errors.

**Preview answer:**

```
{rows: [{column, target: {id, attribute, name, path, unit}, values, first, last, conflicts, errors, allowed,
  reason}],
 skippedLines, errors: [{line, column, message}], samples: [{line, timestamp, values: [..]}]}
```

- `errors` lists the first 50 errors; `samples` the first 20 parsed lines.
- `conflicts` is the number of timestamps that already have a value in the target attribute.
- Without the write right on the target, a row has `allowed: false` and `reason: NO_RIGHT`.

**Import:**
- The server writes the parsed samples per target attribute in chunks of 5000 (`SampleTable` insert).
  - With `conflict: keep`, timestamps that already have a value are left out.
  - With `overwrite`, they are replaced.
- Sample note: `"CSV Import by <account>[; <note>]"`, as in the CC.
- With `recalculate: true`, the dependents of each target are reset from the first imported timestamp
  (`resetDependents`, as the E10.3 history delete).
- Rows without the write right are skipped.
- A line with an error is skipped for that column only.
- `user_log` gets one entry per target.
- Answer: `{rows: [{column, target, written, kept, failed}], dependents: {rows, samples} | null}`.

**Limits:** at most 500,000 values per import and 50 value columns. Larger files get `422 TOO_LARGE`.

**Errors:**
- `404` with `IMPORT_EXPIRED` for an unknown or expired token.
- `422` with one of the codes `NO_TIMESTAMP`, `BAD_FORMAT`, `NO_TARGET`, `TOO_LARGE`, `NOT_A_TARGET_CLASS`.

#### Web app

**Verwaltung → Datenquellen** (`/admin/datasources`), visible to site managers and Sys Admins:
- A table of the sources with:
  - a state badge (OK / Fehler / Leerlauf / –);
  - last and next run, and the cycle;
  - the channels, with overdue ones in red;
  - the actions **Jetzt abrufen**, **Aktivieren/Deaktivieren** and **Öffnen** (object form).
- A click on a row opens the detail view:
  - a channel table: object, path, target row(s) with link, last readout, overdue;
  - **Ziel ändern** (target picker);
  - **Neuer Kanal mit Datenreihe …**: a dialog with the class, the name, the class's required settings (such as
    Node ID, Path, Mapping Identifier or Value Index), the data row folder, name, unit and period, and "Mit bereinigten
    Daten".

**Object form of a data row:** shows "Quelle: <channel> (<data source>)" with links, from `sources`.

**CSV-Import** (`/admin/import`): also reachable as "CSV importieren …" on a data row form, with that row preselected.
The steps are:
1. **File.**
2. **Format:** delimiter, quote, header rows, decimal separator, sheet and time zone, with a raw table of the first
   rows.
3. **Columns:** for each column, one of Zeitstempel, Datum, Uhrzeit, Wert → Datenreihe (row picker, attribute
   `Value`) or Ignorieren, plus a format field with the detected pattern.
4. **Preview:** per row the values, period, conflicts and errors; the choice "Vorhandene Werte behalten" or
   "Überschreiben"; and "Abhängige Datenreihen neu berechnen".
5. **Result.**

#### As built (E10.4 server)

Server `ResourceWebDataSources` (endpoints), `WebDataSources` (overview, detail, trigger, `sources`, target classes,
new target object), `WebImport` (upload store, CSV/XLSX reading, detection, preview, import); tests
`WebDataSourcesTest`, `WebImportTest`. JECommons: `SampleTable.getTimestamps` (time stamps of a range without values).
JEWebService now depends on `poi-ooxml` (Apache 2.0, version of the parent pom). DataCollector: `Launcher` resets
`Manual Trigger` (false at now) also after a run that was due anyway (no unit test, the launcher is not testable).

- Classes: a data source is any class inheriting from `Data Source`, a channel any class inheriting from `Channel`; a
  target object is a readable object below a data source whose class has `Target`, `Target ID` or `Target Id` (the
  first of these the class has). A data source below a data source is not part of the outer one's targets.
- `GET datasources?site=` (site must be readable, else 404; filter = at or below the site). Each source additionally
  has `hasManualTrigger` (the class has "Manual Trigger"). `enabled` and `manualTrigger` are booleans (false when
  unset), `cycleMs` and `latestReportedHours` numbers or null, `timezone` the stored zone id or null,
  `lastRun`/`nextRun` ISO in the server zone. `channels.total` = number of target objects, `overdue` = target objects
  whose readout is overdue, `withoutTarget` = target objects with an empty or unparsable target. Sorted by the joined
  `path`, then name, then id.
- Note parsing: `OK...`, `ERROR[: msg]...`, `IDLE: <ts>`; the part after the last `" | next: "` is the next run.
  `lastRunMessage` is null for a plain `ERROR`. Unparsable time stamps give null; unknown notes `lastRunState: null`.
- `GET datasources/{id}` (400 `NOT_A_DATA_SOURCE` for other objects, 404 if not readable): `targets` in tree order.
  Each entry additionally has `targetAttribute` (the attribute to `PUT` for "Ziel aendern") and `targetValue` (the
  stored text). `channel` = the object itself if it is a channel, else its nearest channel ancestor below the source,
  null if none. `path` = local names between the source and the object (both excluded). `targets[].attribute` is
  `Value` when the target names no attribute; `missing: true` entries have `name: null`, `path: []`,
  `className: null`.
- `POST datasources/{id}/trigger`: body may be empty or `{}`. 403 `RIGHTS` without write right, 400 `INVALID_VALUE`
  if the class has no "Manual Trigger", 400 `NOT_A_DATA_SOURCE`, 403 for API keys. Log action
  `web:admin-datasource-trigger`.
- `sources` on `GET objects/{id}` only for classes `Data` and `String Data`. Only objects below a data source count
  (alarms and other classes with a "Target" are not sources). Entry: `{id, name, className, classLabel,
  dataSource: {id, name}|null, attribute (default "Value"), targetAttribute}`.
- Addition `GET objects/{id}/target-classes` -> `[{name, label, icon, targetAttribute, canCreate, fields}]`: the
  classes with a target attribute allowed below the object (rules as E10.2 `classes`), empty if the object is not a
  data source or below one. `fields` are E10.2 fields without value, leaving out the target attributes,
  "Last Readout", passwords, files, HTML, GPS. The "Neuer Kanal mit Datenreihe" dialog uses them.
- `POST objects/{parent}/target-object`: `attributes` are validated like `PUT attributes` (400 `INVALID_VALUE`);
  empty values are skipped; unknown, target, password and file/HTML/GPS attributes are 400 `INVALID_VALUE`.
  `row.unit` like `PUT .../settings`, set on the row **and** on its Clean Data. `row.period` default `PT15M`.
  `row.cleanData` defaults to true. Errors: 422 `NOT_A_TARGET_CLASS`, 400 `CLASS_NOT_ALLOWED`, 403 `RIGHTS`, plain
  400 for missing `className`/`name`/`row`/`row.parent`/`row.name`. Answer `201 {object, row, clean}`. On an error
  after the first object was created, the created objects are deleted for good (log
  `web:admin-target-object-rollback`) and the request fails (500).
- Navigation: `GET /web/navigation` has `admin.datasources` and `admin.import`, both equal to `admin.objects`.

**Import**
- `POST import/files`: multipart `file`; type by file name (`.csv`, `.txt`, `.xlsx`, else 422 `BAD_FORMAT`); empty
  file 400; above 20 MB 413 `{code: TOO_LARGE}`. Allowed for API keys. Answer additionally has `totalRows` (data rows
  after the header rows) and `detected.thousandSeparator` (`"."`/`","` or null). `sheets` is null for CSV; for XLSX
  `charset`, `delimiter`, `quote` are null and the first sheet is read. `rows` = the first 50 data rows as text
  (XLSX numbers with a dot, dates as `yyyy-MM-dd HH:mm:ss`, `yyyy-MM-dd` or `HH:mm:ss`).
- Detection: charset = BOM, else UTF-8 if valid, else `windows-1252`; delimiter of `;`, `,`, tab, `|` by consistent
  field count (`;` first on a tie); header rows = rows before the first row with a date/time or number cell; decimal
  separator by vote. `ISO` format is only detected for values containing `T`.
- Addition `POST import/parse` `{token, sheet?, charset?, delimiter?, quote?, headerRows?, decimalSeparator?,
  thousandSeparator?}` -> the upload answer (same `token`) read with these settings, missing ones detected.
- Preview/import body: `delimiter` `"\t"` or `"tab"` for the tab; `quote: ""` = no quoting; missing
  `delimiter`/`quote`/`charset` are detected, missing `headerRows` = 0, `decimalSeparator` = `.`, `thousandSeparator`
  = none, `timezone` = server zone, `format` = `ISO`. Patterns are `java.time` patterns, resolved strictly
  (`yyyy` works). XLSX date and number cells ignore format and separators. DST: gaps move forward, overlaps take the
  earlier offset; two lines on the same instant: the later line wins.
- Numbers: spaces (also no-break spaces) and the thousand separator are removed; another `.` or `,` makes the cell
  invalid. LONG attributes need integral values. Target attributes must be DOUBLE, LONG or STRING.
- Errors 422: `NO_TIMESTAMP`, `NO_TARGET` (also: time stamp column used as value column, a column or target used
  twice, other attribute type), `TOO_LARGE` (> 50 value columns, > 500,000 values), `BAD_FORMAT` (charset, delimiter,
  sheet, pattern, zone, separators); 404 `IMPORT_EXPIRED` (unknown, expired or other user's token). A `conflict` other
  than `keep`/`overwrite` is a plain 400.
- Preview: `errors[].line` is the 1-based file line (XLSX: row number), messages in English. Rows without write right
  still show their counts. `target.unit` = display unit label (else input unit) or null.
- Import: refused for API keys (403). Rows without write right are skipped (`allowed: false`, `reason: NO_RIGHT`).
  Rows have `column`, `target`, `written`, `kept`, `failed`, `allowed`, `reason`. Sample note
  `CSV Import by <account>[; <note>]`. Log action `web:admin-import` per target.
- `recalculate: true`: derived dependents (E10.3 rule) of the written targets are reset from the earliest written time
  stamp, dependents that are themselves import targets are left alone; log `web:admin-import-reset`.
- Upload store: in memory per web service instance, at most 5 files per user, 60 minutes; a restart drops all tokens
  (-> `IMPORT_EXPIRED`, the web app asks for the file again).

### E10.5 service status (contract, decided 2026-12-03)

User decisions 2026-12-03:
1. A page "Verwaltung → Dienste" for Sys Admins and site managers (users with the share "Verwalten" on a site).
2. Sys Admins see and change the services; site managers see the service state read-only and the problems of their
   sites only.
3. Content: the service list, stuck data rows (clean data and calculations), data source errors and overdue channels
   (E10.4), reports with an overdue or failed run, disk space (Sys Admin only).
4. Actions on services (Sys Admin only): enable/disable and change the cycle time (attributes `Enable`, `Cycle Time`),
   logged. No start/stop of processes, no logs.

General rules: endpoints below `/web/admin/`, `?lang=` as in E10.2, writes to `user_log` (`ACTION_PREFIX` as in E10.2),
the same access check as the E10.4 pages (Sys Admin or site manager; others 403). Only readable objects are used.

#### 1. Services

`GET services` → `{services: [...], canWrite, disk?}`

```
{id, name, className, classLabel, enabled, cycleMs, maxThreads, state, stateSince, lastReport, perRun,
 versions: {Enable, Cycle Time}}
```

- Services are the objects whose class inherits from `Service` (`JEAlarm`, `JECalc`, `JEDataCollector`,
  `JEDataProcessor`, `JEReport`, `JENotifier`, `JEStatus`, `JEDemo`, `JEOPCUAWriter`, …), sorted by name. Site managers
  get only the service objects they may read (changed 2026-12-03: a service running at a customer site belongs to that
  customer); they get no versions and `canWrite: false`.
- `cycleMs` is `Cycle Time` (milliseconds, as `AbstractCliApp`), `maxThreads` is `Max Number Threads` (null if none).
- `state` from the latest `Status` sample (`AbstractCliApp.setServiceStatus`): `2` → `RUNNING`, `1` → `IDLE`,
  `0` → `STOPPED`; no sample → `null`. `lastReport` is the time of that sample; `stateSince` the time of the first
  sample of the current run of equal values (looked up in the samples of the last 30 days, at most 500).
- `perRun: true` for the classes whose launcher writes `2` at the start of every run (JEDataCollector, JEDataProcessor,
  JECalc, JEAlarm, JEReport, JENotifier, JEDemo). For these `state` becomes `SILENT` when the service is enabled and
  `lastReport` is older than `max(3 × cycleMs, 2 h)` (the process is gone or hangs). Other services never get `SILENT`.
- `canWrite` (top level): Sys Admin. `disk` only for Sys Admins: the file stores of the web service host
  (`FileSystems.getDefault().getFileStores()`, stores with size 0 and pseudo file systems such as `tmpfs`, `proc`,
  `sysfs`, `devtmpfs`, `overlay` left out), each `{name, mount, totalBytes, freeBytes}`. The page says that the
  values are those of the web service host.

`PUT services/{id}` (Sys Admin only, else 403): `{enabled?, cycleMs?, versions: {Enable?, Cycle Time?}}`
- Writes a sample at now for each given field. `versions` as in E5 (latest sample time; 409 when it changed).
- `cycleMs` from 10 000 (10 s) to 7 days, else 400 `BAD_CYCLE`. Answer: the service as in the list. Log action
  `service.update` with the old and new values.

#### 2. Health of the data pipeline

`GET health?site=<id>` → the problems in the readable part of the site (without `site`: all readable sites; for site
managers all their managed sites). Every list is sorted worst first and capped at 200 entries with a `total`.

```
{checkedAt,
 sources: {total, items: [{id, name, path, state, message, lastRun, overdueChannels, withoutTarget}]},
 cleanData: {total, items: [{id, name, path, rawId, rawLast, cleanLast, lagMs, periodMs, canWrite}]},
 calculations: {total, items: [{id, name, path, outputs: [{id, name, last}], inputsLast, lagMs, canWrite}]},
 reports: {total, items: [{id, name, path, startRecord, schedule, overdueSince, lastOutput, failedRequests:
   [{period, requestedAt, message}]}]}}
```

- **sources**: the E10.4 overview entries with `lastRunState = ERROR` or `channels.overdue > 0`, only enabled sources.
- **cleanData**: enabled `Clean Data` objects (attribute `Enabled` true; missing counts as enabled, as JEDataProcessor)
  with a period other than zero whose parent raw row has values. Stuck when the clean row has no value or
  `rawLast − cleanLast > max(2 × period, 2 h)`. `lagMs` is that difference (raw last when the clean row is empty:
  `rawLast − first raw value`). Latest timestamps with one query per attribute (as `WebDataSources`).
- **calculations**: enabled `Calculation` objects. `inputsLast` is the earliest of the latest timestamps of the input
  rows (the inputs as `WebDerived` reads them); stuck when an output row has no value or
  `inputsLast − outputLast > max(2 × output period, 2 h)` (period of the output row; zero/unknown period: 2 h).
- **reports**: enabled `Periodic Report` objects. `overdueSince` = end of the period that starts at `Start Record`
  (one schedule period later, as the report on demand computes periods) plus 1 day; overdue when that is in the
  past. `lastOutput` = time of the latest `Last Report PDF` sample. `failedRequests`: on-demand requests with state
  `FAILED` of the last 30 days (also for reports that are not overdue; such a report is then listed too).
- Rights: `canWrite` per item is the write right on the clean data row / the output row (for "Neu berechnen", E10.3).
  The check runs as the user; nothing is written.

#### 3. Web app

- Route `/admin/services`, item "Dienste" under Verwaltung (after "CSV-Import"), same visibility as "Datenquellen".
- Head: tiles "Dienste" (all OK / n with a problem), "Datenquellen" (errors + overdue), "Bereinigte Daten",
  "Berechnungen", "Berichte"; each tile jumps to its section. Site filter like the data source page.
- Services table: name, state badge (läuft / wartet / gestoppt / keine Meldung, with "seit"), last report, cycle
  (as in E10.4: "alle 15 Minuten"), threads, enabled; Sys Admin: "Aktivieren/Deaktivieren" and "Zyklus ändern …"
  (small dialog with number + unit seconds/minutes/hours).
- Problem sections with links: sources → `/admin/datasources/:id`, rows/calculations → `/admin/objects/:id` and
  "Neu berechnen …" (the E10.3 dialog, when `canWrite`), reports → `/reports?id=`. Empty sections say "Keine Probleme".
- Disk space (Sys Admin): table with mount, size, free, free % (bar; red below 10 %).
- "Aktualisieren" reloads; the page shows `checkedAt`.

#### As built (E10.5 server)

Server `ResourceWebServices` (endpoints), `WebServices` (access check, service list, update, disk), `WebHealth`
(health); test `WebServicesTest`. JECommons: `SampleTable.getTimeRanges` (first and last time stamp of one attribute
for many objects, one grouped query per 500 objects); `WebObjects.Env.timeRanges` uses it. `WebDataSources.list` has
an overload with an object filter (site managers' sites).

- Access: Sys Admin, or site manager = write right on a `Group Directory` whose nearest organisation or building is
  readable (as `admin.objects`); else 403 `RIGHTS`. Navigation: `GET /web/navigation` has `admin.services`, equal to
  `admin.objects`.
- `GET services`: services = objects of a class inheriting from `Service` (outside the recycle bin), sorted by name,
  then id. Additional field `perRun` is always present. `enabled` false when unset; `cycleMs`, `maxThreads` null when
  unset. `stateSince`/`lastReport` ISO in the server zone. `versions` (Sys Admin only; the key is missing for site
  managers) holds the time of the latest `Enable`/`Cycle Time` sample, null without sample.
- Site managers: only service objects with read right (`WebServices.serviceObjects`); Sys Admins all.
- `UNUSED` (2026-12-03) replaces `SILENT` when the service has not reported for more than 7 days (or never) while
  another object of the same class is `RUNNING` or `IDLE`: a left-over service object no process uses. It is no
  problem in the web app ("nicht verwendet"); a shorter silence stays `SILENT`. The PUT reply compares with the other
  objects of the class the same way. Web app cycle texts show minutes with up to two decimals ("alle 7,5 Minuten").
- Each service process writes its `Status` to its own object (`org.jevis.commons.cli.ServiceObjects`): the object set
  as `<jevis><serviceid>ID[ ID…]</serviceid></jevis>` (IDs separated by blanks) in its configuration (or `-o serviceid=…`), else the object
  of its class with the lowest ID. Before 2026-12-03 every process used the first object of an unordered list, so two
  JEDataCollectors (server and customer site) could write into the same object and the other one showed `SILENT`.
- `SILENT` only replaces `RUNNING` or `IDLE`: a service whose last status is `STOPPED` (written by the shutdown hook)
  stays `STOPPED`; no status stays `null`. Threshold `max(3 × cycleMs, 2 h)`, 2 h without cycle.
- `disk`: Sys Admin only, sorted by mount. `mount` = the mount point (Unix, from `FileStore.toString()`) or `C:\`
  (Windows, the label is `name`); stores with size 0 and pseudo file systems (`tmpfs`, `proc`, `sysfs`, `devtmpfs`,
  `overlay`, `squashfs`, `cgroup`, … ) are left out; `freeBytes` is the usable space.
- `PUT services/{id}`: 403 `SYS_ADMIN` for others, 403 for API keys, 404 for unknown/deleted ids, 400
  `NOT_A_SERVICE`. Neither `enabled` nor `cycleMs` given: plain 400. `enabled` must be a boolean (400
  `INVALID_VALUE`); a class without the attribute: 400 `INVALID_VALUE`. `cycleMs` an integral number (or numeric
  string) from 10000 to 604800000, else 400 `BAD_CYCLE`. For each given field, `versions.<attribute>` must be present
  (missing: plain 400); `null` matches an attribute without samples. 409 body = the service as in the list (with
  versions). Log entries (`CREATE_SAMPLE`): `<id>:<attribute>|<old> -> <new>|web:service.update`, one per field.
- `GET health?site=`: `site` must be readable (else 404). For site managers the result is always limited to the
  objects at or below their managed sites (also with `site`; a site outside them gives empty lists). All lists are
  `{total, items}` with at most 200 items; `path` = readable ancestors' local names.
  - **sources**: items additionally sorted ERROR first, then by `overdueChannels` descending, then path/name;
    `state` is `lastRunState` (`ERROR` or the state of an enabled source with overdue channels), `message` =
    `lastRunMessage`.
  - **cleanData**: deviation: a clean data row with **no** `Enabled` sample counts as **disabled** — this is what
    JEDataProcessor really does (`AbstractCliApp.isEnabled` returns false without sample). The raw row = the
    readable parent; rows whose period is zero are skipped, a missing/invalid period gives `periodMs: null` and the
    2 h rule. `periodMs` of calendar periods (P1M) is measured backwards from `rawLast`. Sorted by `lagMs`
    descending.
  - **calculations**: `Enabled` missing = disabled (as JECalc). Inputs = readable `Input` children with the first
    target of `Input Data` (attribute default `Value`); only inputs of type `PERIODIC` or without type count
    (`STATIC`, `NON_PERIODIC`, `ASYNC` inputs would pin `inputsLast` to old values). A calculation whose counted inputs
    have no values is not checked. `lagMs` = the largest `inputsLast − outputLast` of the stuck outputs; for an empty
    output `inputsLast − earliest first input value`. `outputs` lists all readable output rows (`last` null when
    empty); `canWrite` = write right on all of them. Sorted by `lagMs` descending.
  - **reports**: classes inheriting from `Periodic Report`, `Enabled` missing = disabled (as JEReport/JEStatus).
    `Start Record` is read in the report's `Time Zone` (else server zone); `schedule` is upper case; custom or
    unknown schedules are never overdue. `overdueSince` is null when the report is not overdue. `lastOutput` = time of
    the latest `Last Report PDF` sample. `failedRequests` (newest failure first): requests whose **latest** status is
    `FAILED` and was written in the last 30 days; `period` = the requested period start (ISO), `requestedAt` = time of
    the request sample (null if the request is older than 31 days), `message` may be null. Only reports with a status
    sample in the last 30 days are read. Sorted: overdue first (oldest `overdueSince` first), then by number of
    failures.
- Queries: services 5 grouped queries + 1 per service (`Status`, newest 500); health: the E10.4 overview for the
  sources, and per section a few grouped queries (`latestValues` / `timeRanges` per attribute), plus 2 sample reads
  per report with a recent on-demand status.

### Origin of rows (decided 2026-12-04, tender point 11)

The Control Center shows a calculator icon for the output rows of calculations and jumps from a row to its
calculation or channel ("Gehe zu Quelle"). The web app gets the same.

**Tree items** (`tree`, `tree/search`, `objects/{id}`) carry `origin`:
- `"calculation"`: the object is the output target of a readable calculation (as `JEVisTree.loadCalcFilter`);
- `"channel"`: a Data or String Data row that a readable data source object (channel, data point) targets (the
  `sources` of E10.4);
- `null` otherwise, and for every class without a "Value" attribute. A link carries the origin of its target.

**Object detail.** `GET objects/{id}` of a class with a "Value" attribute adds:

```
calculatedBy: [{id, name, path, via: {id, name} | null}]
usedIn: [{id, name, path, variable, via: {id, name} | null}]
```

- `calculatedBy`: the readable calculations whose output targets the object. For clean, math and forecast data the
  nearest row above with a calculation is used instead, named in `via` (the clean data of a calculated row).
- `usedIn`: one entry per input of a readable calculation whose "Input Data" targets the object or an object below
  it (`via`, e.g. the clean data of a meter); `variable` is the input's "Identifier", else its object name. Sorted by
  calculation name.
- `path`: the names of the calculation's ancestors (title of the link).
- Both read the calculation graph of `WebDerived` once per request.

**Web app.**
- Object tree: calculator icon for `calculation`, a small plug badge on the class icon for `channel`; the tooltip
  names the origin.
- Object form head: "Berechnet von" and "Verwendet in" with links to the calculations, next to "Quelle".
- Links ("Gehe zu"): the output of a calculation, the inputs of a formula, and every known target of an object or
  attribute target field open the target object.

## R05: meters with several registers

Contract and rules: docs/METER-REGISTERS.md ("Meter Register" objects below a meter, logic in
`org.jevis.commons.object.MeterRegisters`; server code `WebMeterRegisters`). All additions are additive: a meter
without "Meter Register" objects answers exactly as before.

- `GET /web/readings`: `registers` per meter with registers (main first, then by kind and name; duplicates left
  out); the meter's `due` is the most urgent `due` of its read registers. With `?round=`: `doneInRound` needs a
  reading of every read register with a usable manual row that is not filled automatically.
- `POST /web/readings/{meterId}`: optional `row` (any register row of the meter, including the main row).
- `POST /web/registers/meters/{id}/exchange`: `registers: [{row, oldReading, newReading}]`; answer
  `registers: [{row, samples}]`; all or nothing.
- `GET /web/reading-rounds/{id}/sheet.pdf`: one line per additional read register below the meter.
- `GET /web/readings/review`: items of a register carry `register: {id, name, code, kind}`;
  `POST /web/readings/review/{meterId}` takes `row`.
- `GET /web/registers/meters`: `canEditRegisters` on every meter row; `meterRegisters` and `exchangeRegisters` on
  meters with registers.
- `POST /web/registers/meters/{id}/meter-registers`, `PUT …/meter-registers/{registerId}`,
  `DELETE …/meter-registers/{registerId}?version=` (recycle bin), `GET …/meter-registers/candidates`.

## R11: traceable corrections (decided 2026-12-09)

Contract and "As built" notes: [CORRECTIONS.md](CORRECTIONS.md). In short:

- Table `sample_history` (migration `V18__Sample_History.sql`), written by `SQLDataSource.setSamples` /
  `deleteSamplesBetween` / `deleteAllSample` for "Value" of raw data rows (Data, String Data, Base Data and heirs, not
  calculation outputs) when a person (access token, session, Basic; not API key) overwrites a value with another value
  or note, or deletes values.
- `reason` required (`400 {"error": "reasonRequired"}`) on: `POST rows/{id}/values` and `POST readings/{meterId}` at an
  existing time stamp (the `409` says `reasonRequired: true`), `DELETE rows/{id}/values?reason=`, review `IGNORE`
  (`comment`), `POST registers/meters/{id}/exchange` at existing time stamps, `PUT objects/{id}/attributes/Value`
  over an existing sample, `DELETE objects/{id}/attributes/Value/samples?reason=`, `POST import` with
  `conflict: "overwrite"` and conflicts; dashboards' value editor passes `reason` through.
- New: `GET rows/{id}/corrections`, `GET corrections`, `GET corrections/export?format=csv|xlsx`, REST v1
  `GET objects/{id}/attributes/{att}/history`; v1 `POST`/`DELETE …/samples` take `reason` and `source=cc|app|api`.
- Markers: `corrected: n` per sample in `registers/objects/{id}/history` and `objects/{id}/attributes/{name}/samples`;
  `corrected: [ms]` per row of `analyses/{id}/data`, `analyses/preview/data` and `dashboards/{id}/data` (series).
- CSV import: plausibility warnings in the preview (`warnings`, `firstWarnings`), `confirmWarnings: true` to apply.

## R12 marks of estimated values (contract, decided 2026-12-09)

Data processing rules in `docs/DATA-PROCESSING.md` ("Readings split day-exactly"). The note of a clean or aggregated
value is parsed on the server by `org.jevis.commons.dataprocessing.ValueMarks`; the web app never parses note tokens.

- `POST analyses/{id}/data`, `POST analyses/preview/data`, `POST dashboards/{id}/data`: each sample tuple gets a 4th
  element `mark` when the value is (partly) estimated or otherwise marked, else the tuple stays 3 long:
  `[millis, value, note, {"est": 0.38, "kinds": ["split"], "text": "38 % anteilig aus Ablesungen verteilt"}]`.
  `est` 0–1 (share of the value that is estimated; 1 for gap filling, limit/delta replacement), `kinds` from
  `split|gap|limit|delta|user|exchange|forecast`, `text` in the request language (de/en), several kinds joined with "; ".
  `note` stays the raw note (old clients).
- `stats` of a row gets `est` = value-weighted estimated share of the shown values (0–1, omitted when 0).
- `GET web/admin/objects/{id}/attributes/{name}/samples` (object tree history) and the row history of the meter
  pages: each sample gets `mark` (same object) when marked.
- Web app: estimated values in charts lighter (bars hatched, line points hollow), a tag "geschätzt" / "estimated" with
  the share in tables (cell title = `text`), tooltip line with `text`; the legend/statistics show "davon geschätzt
  x %" when `stats.est` > 0.
- Control Center: same `ValueMarks` in `ChartDataRow`/`XYChart`/`TableEntry` (tooltip text, hollow/lighter points,
  table column note text instead of raw tokens).
- JEReport: cells filled from a data link whose value has `est` > 0 get the italic grey style and an Excel comment with
  `text`; the PDF shows the style (comments are not printed).

### As built (web service and web app, 2026-12-09)

- Sample tuples: `[millis, value, note, mark]`, `mark = ValueMarks.of(note).toJson(lang)` = `{"est": 0.38, "kinds":
  ["split"], "text": "…"}` (`est` rounded to 3 decimals); unmarked samples stay 3 long. Built in
  `ResourceWebAnalysis.rowDataJson(row, language)`, so analysis data, analysis preview, the series of dashboard widgets
  and the dashboard preview share it. Marks with `est` 0 (`userValue`, `mx`) also get a `mark` (`est: 0`).
- `stats.est` = `ValueMarks.combine` over the shown numeric values (weighted by |value|), 3 decimals, omitted when 0.
- Dashboard Value widgets (not in the contract): the row gets `mark` when the total / manipulated value is made of
  marked values (`RowDataLoader.estNote`: the virtual total sample carries `est(p,kinds)`).
- `GET web/admin/objects/{id}/attributes/{name}/samples`: `mark` per sample (language: `lang` of the objects API);
  `GET web/registers/objects/{id}/history?lang=`: `mark` per sample. Password and file attributes never get a mark.
- Language: the POST data endpoints (`analyses/{id}/data`, `analyses/preview/data`, `dashboards/{id}/data`,
  `dashboards/preview`) take `?lang=` **or `"lang"` in the JSON body** (the web app sends it in the body, so the request
  paths stay unchanged), else Accept-Language, else English.
- Aggregation (`AggregationProcessor`): the note becomes `Aggregation(…),est(p,kinds)` when any aggregated value is
  marked; an empty period of a mean value (not a quantity) now stays empty, sums still get 0.
- Web app: `src/analysis/marks.ts` (helpers), `components/marks/EstimatedTag.vue` (tag "geschätzt 38 %" / "markiert",
  title and screen reader text = `text`), `styles/marks.css`. Charts: estimated bars `opacity 0.55` + hatching decal,
  line / scatter points `emptyCircle` (lines with more than 60 points draw no symbols, there only the tooltip shows the
  mark); tooltip shows `text` instead of the raw note. Analysis table: lighter italic value + tag, cell title `text`;
  statistics table: "davon geschätzt x %" under the row name; dashboard charts: the same in the legend. Dashboard
  table / value widgets, object tree history and meter page history: the tag.

### As built (Control Center, JEReport, 2026-12-09)

Control Center (`JEVisControlCenter`), texts from `ValueMarks.text` in the language of the Control Center (German or
English), helpers in `application/Chart/data/MarkStyle` (`MarkStyleTest`):

- Chart: `Note` also recognises `split(…)`, `est(…)` and `mx`. A split or aggregated estimated value gets the chart label
  `~38%` (gaps, limits and jumps keep G / L1 / L2 / D1 / D2), a meter exchange `MX`; the labels are joined with ", ".
  The labelled marker of an estimated value (`CustomMarkerRenderer`, note data set) is drawn in a lighter row colour
  with a dashed frame. Like all note labels it is shown only with "Symbole anzeigen" (show icons) on; the line and
  bar renderers are unchanged.
- Crosshair tooltip: the value of an estimated point is italic and grey, the mark text is shown in a line below the
  row.
- Legend table (`TableHeader`, `TableEntry`): the note column shows the classic labels plus the tag "geschätzt 38 %" /
  "estimated 38 %" ("markiert" / "marked" for `mx`, `userValue`), tooltip = mark text; the value cell of an estimated
  value is italic and grey, its tooltip = mark text and the R11 correction summary (the ● marker of a corrected value
  stays). The sum cell gets "(davon geschätzt 12 %)" / "(of which estimated 12 %)" = value-weighted share of the
  shown values (`ValueMarks.combine`).
- Table chart (`TableChartV`): estimated values italic and grey, tooltip "geschätzt 38 %" + mark text.
- Value table in the configuration (`SampleTable`): attribute "Value" of Clean Data (and heirs) gets a read-only column
  "Kennzeichnung" / "Mark" (key `sampleeditor.column.mark`, fallback via `PluginSidebar.text`) with the mark text,
  italic grey when estimated; the editable note column keeps the raw note.
- `RowNote` / `DataPointNoteDialog` (detailed note texts) are unchanged.

JEReport:

- Every value map of a report link (`ProcessHelper.getSampleMap`, also the "last value" links) gets `est` (estimated
  share 0–1, 3 decimals) and `mark` (German text) when the note is marked (`ReportMarks.put`); unmarked values stay
  `{value, unit, timestamp}`. Reports have no language setting, the texts are German like `ReportInfo`.
- A sum or mean that JEReport builds itself (period mode RELATIVE with aggregation) gets the note `est(p,kinds)` of
  its parts, so it is marked too.
- Styling without template changes: `TemplateTransformator` uses `MarkingPoiTransformer` (a JXLS `PoiTransformer`).
  A template cell holding exactly one value expression `${<x>.value}` (e.g. `${link.value[0].value}`, `${s.value}` in a
  `jx:each`) is checked after filling: when `<x>.est` > 0 the cell gets a copy of its style with an italic grey font
  and an Excel comment with `<x>.mark` (author "JEVis"). Cells with other or several expressions are not touched.
  The PDF (LibreOffice from the XLSX) shows the style, comments are not printed.
- Template variables for own layouts: `${link.value[0].mark}` (text, empty when unmarked), `${link.value[0].est}`
  (share 0–1, e.g. with a percent number format; empty when unmarked), in loops `${s.mark}` / `${s.est}`. Example
  remark column: `${s.mark}` next to `${s.value}`.
- Word templates (`DocxFiller`) take the formatted cell values and show no marks.
- Tests: `ReportMarksTest` (value maps, combined note, expression matching, a filled template with a split value,
  a gap in a `jx:each`, a meter exchange without style).
