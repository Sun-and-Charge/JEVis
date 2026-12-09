# Data processing: period conversion (JEDataProcessor)

How "Clean Data" turns raw values of one period into clean values of another ("Period" of the raw row and of the
clean row, "Value is a Quantity", "Conversion to Differential"). Code: `JECommons/.../dataprocessing/processor`
(`PrepareStep`, `DifferentialStep`, `AggregationAlignmentStep`); the service works in batches of "processing size"
clean periods (50,000 by default), each batch starts at the last written clean value.

## Rules (2026-11-27)

| Raw → clean | Consumption (quantity) | Counter readings (differential) | Mean values (no quantity) |
|---|---|---|---|
| shorter raw period (e.g. 15 min → hour, day, month) | sum of the raw values in the clean period | reading at the end of the clean period − reading at its start | mean of the raw values |
| same period | the raw value | days, weeks, months, years: reading at the end of the period − reading at its start (the value on 1 January is the consumption of January); shorter periods: difference to the reading before, stamped at the end | the raw value |
| longer raw period (e.g. month → day, hour → 15 min) | the raw value split evenly over the clean periods of its raw period (stamped at the start of the raw period) | the consumption since the reading before, split evenly over the clean periods between the two readings | the raw value for the clean periods of its raw period |

- Clean periods shorter than a day are stamped at their end, days/weeks/months/years at their start.
- Counting clean periods uses local time: a month with the change to summer time has 31 days, not 30.96.
- No clean value before the first raw value: intervals without raw data before it stay empty (no 0). Mean values
  without raw data stay empty everywhere (a temperature of 0 is a value).
- The last raw value of a split covers its whole raw period, also when a batch stopped inside it; a row whose last clean
  value is newer than its last raw value is processed until the end of that raw period (`CleanDataObject.checkConfig`).
- Batches start at the start of a raw period (date and time of day); counter readings use the reading before the
  batch from the raw values, so batch boundaries and gaps between readings do not lose consumption.

## Changes of 2026-11-27 (values of existing rows change when they are processed again)

- Counter readings into days, weeks, months, years: the reading at the start of the period belongs to the period
  before. Before, the values were shifted by one raw step (e.g. a day value ran from 23:45 to 23:45) and the last raw
  step of the last period was lost.
- Monthly clean data of counters: the last month was not calculated (one month was subtracted in UTC); monthly
  values in general: the last month was missing (one month was added in UTC to the last raw value).
- Counter readings into the same calendar period: the value on the 1st is the consumption of that month (user
  2026-11-27, aligned with the other day and month values and the cost calculation); before, the bugs above put the
  consumption of January on 1 February in some cases.
- Splitting into shorter periods: the rest of the last raw period, the share of each clean period across batch
  boundaries and gaps, the day count across the change to summer time, 15 → 5 minutes (wrong interpolation for
  counters, widened intervals).
- Zeros before the first raw value and zeros for mean values without data are no longer written.
- First run without clean data: starts on the local day of the first raw value (in UTC it was a day earlier).

## Tests

`JECommons/src/test/.../processor/CleanPeriodMatrixTest` runs the real steps in batches (harness
`CleanPipelineHarness`, like `ProcessManager.start()` and `ImportStep`) for 19 period pairs (1 min, 5 min, 15 min,
hour, day, month, year in both directions and equal) × consumption, counter readings and mean values × batch size
50,000 and 997 (batch boundaries inside raw periods), over both changes of daylight saving time; `CleanPeriodStampTest` checks the time stamps of day, month and year
values (start of the period). Checks: the clean
values add up to the raw consumption (counters: last − first reading), every clean period of a split has a value, no
value before the first raw value, mean values of a constant row stay constant. Month → 15 minutes is not run with
997: a batch must hold the clean periods of one raw period (2,976 quarter hours a month). Debugging one case:
environment `HARNESS_ONLY="PT15M P1M COUNTER 50000"` prints the intervals of each batch.

## Readings split day-exactly (R12, 2026-12-09)

Readings taken on arbitrary days (a meter read on 03.02. and 06.03.) are no longer moved to the nearest period
boundary. Their consumption is distributed to the clean periods in proportion to time (or to a reference row), so
calendar months and days are exact and the sum of every reading interval is kept. Decisions of the user, 2026-12-09:
split in the data processing, linear with optional weighting, all counter rows switch over, marks visible in the web
app, the Control Center and reports.

**Which rows ("reading rows").** Clean Data with "Conversion to Differential" whose raw row has a period of a day or
longer (P1D, P1W, P1M, P3M, P1Y) or no period (irregular readings). Shorter raw periods (15 min counters) keep the rules
above. Consumption rows and mean values are unchanged. A batch is split only when all its clean periods are counter
periods; periods before the start of the "Conversion to Differential" setting are accepted when no reading lies before
that start (settings saved on the day of the first reading). If readings exist before it, such a batch keeps the former
steps.

**Rule.** For two consecutive readings r1 at t1 and r2 at t2 the consumption c = r2 − r1 is distributed to every clean
period P that overlaps [t1, t2]:

- linear: c × |P ∩ [t1, t2]| / (t2 − t1), durations in real time (a day with the change to summer time has 23 hours);
- weighted (Clean Data attribute "Distribution Reference" = a data row, e.g. degree days or a 15 min meter):
  c × W(P ∩ [t1, t2]) / W([t1, t2]), W = sum of the reference values, a reference value covering a time span only
  partly counts with its overlapping share; if W([t1, t2]) ≤ 0 or the reference has no value in [t1, t2] the interval
  falls back to linear (mark `split(…,l)`);
- c < 0 is handled like today (counter overflow, reset by period); otherwise the interval gives no consumption and
  the clean periods it covers are marked `wcv`.

**Open period.** A clean period gets a value only when the readings cover it completely (its end ≤ the last reading).
The period with the last reading stays empty until the next reading arrives; then it is calculated in the next run (the
batch starts at the first clean period without value, the reading before it comes from the raw values).

**Meter exchange.** An exchange writes the final reading of the old meter at ts − 1 s and the start reading of the new
meter at ts, both with the note "Meter Tausch" (`ResourceWebEditRegisters`, CC meter change), or a sample with the note
`cc`. The interval between the two readings of an exchange has no consumption; the consumption before the exchange is
old final − reading before, after it next reading − new start. Marked `mx` on the clean periods that contain the
exchange.

**Marks** (tokens in the clean note, comma separated like the other notes; parsed by `org.jevis.commons.dataprocessing.ValueMarks`):

| Token | Meaning |
|---|---|
| `split(p)` / `split(p,w)` / `split(p,l)` | p = share of the value in percent (0–100, rounded) that was distributed from reading intervals not lying completely inside the period; `w` weighted by the reference row, `l` weighting fell back to linear. Readings on the period boundaries give `split(0)`. |
| `mx` | a meter exchange lies in the period |
| existing `gap(…)`, `limit(…)`, `delta(…)`, `userValue`, `forecast…` | unchanged, now also shown in the web app and reports |

`ValueMarks.of(note)` gives `estimatedShare` (0–1: `split` share; gap filling, limit and delta replacement = 1; a
user value = 0) and `kinds` (`split`, `gap`, `limit`, `delta`, `user`, `exchange`, `forecast`) plus a readable text per
language (de/en), e.g. "38 % anteilig aus Ablesungen verteilt", "Lücke gefüllt (Interpolation)", "Grenzwert
überschritten, ersetzt durch Vorgabewert".

**Aggregation keeps the marks.** `AggregationProcessor` (analyses, dashboards, reports with an aggregation) writes the
note `Aggregation(…)` plus `est(p)` = value-weighted estimated share of the aggregated values in percent and the kinds
found (`est(38,split,gap)`); a period without values stays empty instead of 0 only for mean values (sums keep 0 as
today).

**Switching existing rows.** All reading rows are recalculated once after the update: a script lists the candidates
(read-only dry run: clean row, raw period, first reading, number of readings, dependent rows) and then uses the existing
"Neu berechnen" (`POST /web/admin/objects/{id}/recalculate` with `from: null`, E10.3) per clean row, so JEDataProcessor and JECalc redo the clean
values, math data and calculations. Live only after the dry run and the user's OK.

**Tests.** `ReadingSplitTest` (pure distribution: linear, weighted, fallback, DST, open period, exchange, overflow),
`CleanPeriodMatrixTest` extended by off-boundary readings (03.02./06.03.) and irregular readings into P1D/P1M/PT15M in
batches, month sums against a hand calculation; `ValueMarksTest`; aggregation marks.

### As built (2026-12-09)

- **Classes.** `org.jevis.commons.dataprocessing.processor.ReadingSplit` (pure distribution, no JEVis objects:
  readings, clean periods, reference spans in; value, note, share out) and `processor.steps.ReadingSplitStep`.
  `ProcessManager.addDefaultSteps`: Prepare → ReadingSplit → PeriodAlignment, FillGap, Differential (skipped for a
  reading-split batch) → Scaling → AggregationAlignment (skipped) → Limits → Delta → Import.
- **Detection per batch** (`ReadingSplitStep.isReadingRow`): "Period Alignment" on, and every interval of the batch is
  differential, has a clean period other than 0 and a raw period of 0 or containing days/weeks/months/years.
  Otherwise the old steps run unchanged.
- **Clean periods** come from the `PrepareStep` intervals: days and longer from the time stamp (start) plus the
  period in local time, shorter ones from the time stamp (end) minus the period.
- **Readings** are read from the raw row for the batch range, plus the reading before (and the one before that when it
  is a "Meter Tausch" reading, so that an exchange pair is not split) and the first reading after; the loaded raw
  samples are used where they cover them, else growing search windows. User data replaces a raw reading of the same
  time stamp and marks the periods it touches `userValue`.
- **Import.** For a reading-split batch `ImportStep` deletes exactly the range of the batch's time stamps (also for
  months, where other rows do not delete), then writes the values that are not empty; a period without a value loses
  its old one.
- **Note** of a value: `diff` + flags (`cof`, `rbp`, `wcv`, `mx`, `userValue`) + `split(p[,w|l])`, then
  `scale(…)` from the scaling step (and `userNotes`). Every value of a reading row has a `split` token,
  `split(0)` when all its reading intervals lie inside the period.
- **Distribution Reference**: Clean Data attribute (`var/classes/Data/Clean Data.json`, String, gui "Object
  Target", position 22, names/descriptions de/en in `var/i18n/Data/CleanData.json`), read by
  `CleanDataObject.getDistributionReference()` (attribute target or "Value" of the target object). Reference values
  are loaded for [first reading − max period of the reference row, last reading + max period]; values of a period
  shorter than a day cover the period before their time stamp, days and longer the period from it, values of a row
  without period count as instants.

**Deviations / decisions not in the contract.**

- The first period of a row (it contains the very first reading) gets the consumption from that reading on (a part of
  the period); only the end is checked by the open-period rule, as written in the contract.
- Reset by period: the reading after the reset is distributed over the whole reading interval (like the differential
  step), not only over the part after the reset boundary. A reading of 0 after a positive one stays `wcv` even when an
  overflow value is set (as in the differential step).
- `cc` is matched as a token (`acc` is not a counter change; the differential step used `contains`).
- `mx` goes on the periods with a positive overlap with the exchange interval (ts − 1 s, ts): an exchange at 00:00
  of the 1st marks the month before.
- Share p uses absolute values; for a value of 0 it is the share of time.
- The weighted mode also falls back to linear (`split(p,l)`) when the reference does not cover the whole reading
  interval [t1, t2): the spans of the reference values (a value with a period covers that period, see above) must
  join without a gap from t1 to t2, so every day of the interval needs its degree-day value and every quarter hour its
  15-minute value; one missing value is a gap. Values of a reference row without period are instants and cannot
  cover time: there one value in the interval is enough (as in the contract). The check is per reading interval: an
  interval beside a gap stays weighted.
- Suspected bug (a), downsampling counters after a gap (`AggregationAlignmentStep`): confirmed and fixed (search
  from the interval before, else the reading before from the raw samples; `CounterGapTest`). Irregular readings now
  take the reading split instead. With batches of only a few days the old path still loses one quarter hour at some
  batch starts (15-minute counters into days; not reachable with the service's 50,000).
- Suspected bug (b), month assignment in `AggregationProcessor`: values count in [start, end) of their time stamp,
  so the end-stamped last quarter hour of a month (01.02. 00:00) counts in the next month. JEDataProcessor sums
  consumption into days and months the same way, so analyses and monthly clean data agree; not changed (a fix would
  have to change both together). Pinned by `AggregationMonthBoundaryTest`.
- Not built here: `est(…)` marks in `AggregationProcessor`, the dry-run/recalculation script for switching existing
  rows.
