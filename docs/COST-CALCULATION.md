# Cost calculation: price periods and HT/NT (R06)

The cost calculation of accounting configurations and result calculation templates (`org.jevis.commons.trc.ResultCalculator`)
is shared by the Control Center (AccountingPlugin, TRC), the web app (`POST /web/costs/{id}/result`) and the invoice
check (R03, docs/ENERGY-INVOICES.md). Tender point R06 (user decisions 2026-12-04): a tariff that changes inside a
billing period is split exactly by day; high/low tariff (HT/NT) by the times of the contract.

## Price periods

- **When:** a `NON_PERIODIC` or `YEARLY_VALUE` input (without time restriction) has a sample with a *different* value
  inside the time frame, or the time frame crosses a new year and the template has a `YEARLY_VALUE` input. A sample is
  valid from the start of its day in the time zone of the calculation (the site's; the web contract editor stores
  prices at 00:00 of "gültig ab"). Without such a change nothing differs from before.
- **How:** the time frame is split at these days; the whole template is evaluated for each period, so chained formulas
  (`M_ENERGY = M_Verbrauch × Satz`, `M_Netto = Σ …`, `R_Soll`) are computed per period and then combined.
- **Inputs per period:**
  - `NON_PERIODIC`: the value valid at the start of the period (last sample at or before it; a sample during the first
    day counts for the whole day).
  - `YEARLY_VALUE`: the value valid at the start of the period (before: the last sample of the calendar year, even a
    later one, and nothing from earlier years); if none is valid yet, the first sample of the year. Prorated by the
    days of the period and the days of its year.
  - `SUM` / `AVG`: values at most one day apart (15 min, hourly, daily clean data) use the values of the period.
    Coarser values (one invoice value, monthly readings) are taken for the whole time frame; sums of quantity inputs
    are shared by days (`days of the period / days of the time frame`, pro rata temporis).
  - `MIN` / `MAX` (e.g. the peak for the demand charge) and inputs or formulas with a time restriction: whole time frame.
- **Combining:** formulas with a time restriction keep their value; formulas that depend on a quantity `SUM` or a
  `YEARLY_VALUE` input (directly or through summed formulas) and whose output has a quantity unit (kWh, m³, €) or no
  unit are summed; all others (prices in ct/kWh or €/a, peaks in kW, constants) are averaged weighted by days. A ratio
  formula without unit (e.g. average price = cost / consumption) would be summed: give such outputs their unit.
- **Result:** `TrcResult.getSegments()`: per period `from`, `to`, `days`, the values of the value cells and all formula
  results. Web: `segments` in `POST /web/costs/{id}/result` and in the invoice check result (docs/WEB-API.md).

## High and low tariff (HT/NT)

- **Contract:** new attribute **"HT Times"** (string) on "Electricity Supply Contractor", e.g.
  `Mo-Fr 06:00-22:00; Sa 07:00-13:00` (`TariffTimes`): entries separated by `;` or a line break, days `Mo Di Mi Do Fr Sa
  So` or `Mo Tu We Th Fr Sa Su` with ranges and lists, local times, `24:00` for midnight. Everything else and the
  holidays of the site (building "Holidays"/"Custom Holidays", `HolidayCalendar`) is NT. Empty = `Mo-Fr 06:00-22:00`.
  Prices: "Energy Price HT" and "Energy Price NT" as before (with history, so they split into price periods too).
- **Template:** a `SUM` input gets `tariffZone` `HT` or `NT` and as `dependency` the id of a `STRING` input that reads
  "HT Times" of the contract (the Control Center's input editor: "Tarifzone"). It then sums only the values in its
  zone. A value counts to the time just before its time stamp (consumption values are stamped at the end of their
  interval: the value at 06:00 is 05:45–06:00 and NT). Values coarser than one hour cannot be split: they count
  completely to HT, warning `TARIFF_ZONE_COARSE`; unreadable times: default, warning `TARIFF_TIMES_INVALID`.
- **Meters with HT/NT registers (R05, docs/METER-REGISTERS.md):** an HT or NT register ("Meter Register" below the
  meter) has its own row that holds only HT or only NT consumption. Cost templates use these register rows as
  inputs directly (one `SUM` input per register, `tariffZone` empty, no "HT Times" dependency): no time split. The
  split by "HT Times" stays for meters with a single register. A total register next to HT/NT does not count to
  the consumption ("Counts to Consumption" off), so it must not be added as a further input.
