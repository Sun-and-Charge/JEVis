<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ActionStatistics } from '../../iso/actions'
import { formatIsoDate, formatMoney, formatWithUnit } from '../../iso/format'
import KpiTile from '../page/KpiTile.vue'
import KpiTiles from '../page/KpiTiles.vue'

/* Key figures of the filtered actions (like the Control Center's statistics above the action table) as KPI tiles. */

const props = defineProps<{ stats: ActionStatistics }>()
const { t, locale } = useI18n()

const money = (v: number) => formatMoney(v, locale.value)
const kwh = (v: number) => formatWithUnit(v, 'kWh', locale.value)
const tonnes = (v: number) => formatWithUnit(v, 't', locale.value)

const gross = (v: string) => `${t('iso.stats.gross')} ${v}`
const statusNote = computed(() => props.stats.statuses.map((s) => `${s.status} ${s.count}`).join(' · '))
const statusTotal = computed(() => props.stats.statuses.reduce((sum, s) => sum + s.count, 0))

const sinceLabel = computed(() =>
  props.stats.since.from ? t('iso.stats.sinceDate', { date: formatIsoDate(props.stats.since.from, locale.value) }) : t('iso.stats.sinceDone'),
)
</script>

<template>
  <section class="iso-stats" aria-labelledby="iso-stats-title">
    <h2 id="iso-stats-title" class="visually-hidden">{{ t('iso.stats.title') }}</h2>
    <KpiTiles :label="t('iso.stats.title')">
      <KpiTile :label="t('iso.stats.investment')" :value="money(stats.investment)" />
      <KpiTile :label="t('iso.stats.savings')" :value="money(stats.savings)" :note="gross(money(stats.savingsGross))" variant="ok" />
      <KpiTile :label="t('iso.stats.consumption')" :value="kwh(stats.consumption)" :note="gross(kwh(stats.consumptionGross))" />
      <KpiTile
        :label="sinceLabel"
        :value="money(stats.since.moneyNet)"
        :note="`${gross(money(stats.since.moneyGross))} · ${t('iso.stats.energyNet')} ${kwh(stats.since.kwhNet)} · ${t('iso.stats.energyGross')} ${kwh(stats.since.kwhGross)}`"
        variant="ok"
      />
      <KpiTile :label="t('iso.stats.co2', { since: sinceLabel })" :value="tonnes(stats.since.co2Net)" :note="gross(tonnes(stats.since.co2Gross))" />
      <KpiTile v-if="stats.statuses.length" :label="t('iso.stats.statuses')" :value="statusTotal" :note="statusNote" variant="info" />
    </KpiTiles>

    <div v-if="stats.media.length" class="iso-mini-wrap">
      <table class="iso-mini iso-media">
        <caption>{{ t('iso.stats.perMedium') }}</caption>
        <thead>
          <tr>
            <th scope="col">{{ t('iso.actions.col.medium') }}</th>
            <th scope="col" class="num">{{ t('iso.stats.mediumChange') }}</th>
            <th scope="col" class="num">{{ t('iso.stats.mediumCo2Year') }}</th>
            <th scope="col" class="num">{{ t('iso.stats.mediumSinceNet', { since: sinceLabel }) }}</th>
            <th scope="col" class="num">{{ t('iso.stats.mediumSinceGross') }}</th>
            <th scope="col" class="num">{{ t('iso.stats.mediumCo2Net') }}</th>
            <th scope="col" class="num">{{ t('iso.stats.mediumCo2Gross') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="m in stats.media" :key="m.id">
            <th scope="row">{{ m.name }}</th>
            <td class="num">{{ kwh(m.diff) }}</td>
            <td class="num">{{ tonnes(m.co2PerYear) }}</td>
            <td class="num">{{ kwh(m.kwhNet) }}</td>
            <td class="num">{{ kwh(m.kwhGross) }}</td>
            <td class="num">{{ tonnes(m.co2Net) }}</td>
            <td class="num">{{ tonnes(m.co2Gross) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
