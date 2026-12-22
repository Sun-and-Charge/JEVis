<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { WidgetConfig, WidgetData } from '../../api/dashboard'
import { formatNumber } from '../../analysis/format'
import type { WidgetContext } from '../../dashboard/context'
import { rankingView, type RankingEntry } from '../../dashboard/ranking'
import { widgetDecimals } from '../../dashboard/values'

/**
 * Ranking widget (tender point 05): one bar per row (building, area, meter) with its value over the interval, divided
 * by its reference value if one is set, sorted, optionally only the first n and with the average as a dashed line.
 */
const props = defineProps<{ widget: WidgetConfig; data: WidgetData | undefined; ctx: WidgetContext }>()
const { t } = useI18n()

const view = computed(() => rankingView(props.widget, props.data))

function valueText(e: RankingEntry): string {
  if (e.value == null) return t('dashboard.ranking.noValue')
  return formatNumber(e.value, props.ctx.locale, widgetDecimals(props.widget, { decimalDigits: e.decimalDigits ?? -1 }))
}

function stateText(e: RankingEntry): string {
  switch (e.state) {
    case 'NO_DIVISOR':
      return t('dashboard.ranking.noDivisor')
    case 'NO_PERMISSION':
      return t('dashboard.ranking.noAccess')
    case 'OK':
      return ''
    default:
      return t('dashboard.ranking.noData')
  }
}

const averageText = computed(() => {
  const v = view.value
  if (v.average == null) return ''
  const value = formatNumber(v.average, props.ctx.locale, widgetDecimals(props.widget))
  return t('dashboard.ranking.average', { value: v.unit ? `${value} ${v.unit}` : value })
})
</script>

<template>
  <div class="ranking">
    <p v-if="!view.entries.length" class="note">{{ t('dashboard.ranking.empty') }}</p>
    <ol v-else :aria-label="widget.title || t('dashboard.ranking.label')">
      <li v-for="e in view.entries" :key="e.key" :class="{ off: e.value == null }">
        <span class="rank">{{ e.rank ?? '' }}</span>
        <span class="name" :title="e.name ?? t('dashboard.ranking.noAccess')">{{ e.name ?? t('dashboard.ranking.noAccess') }}</span>
        <span class="bar" aria-hidden="true">
          <span class="fill" :style="{ width: (e.share * 100).toFixed(2) + '%', background: e.color }"></span>
          <span v-if="view.averageShare != null" class="avg" :style="{ left: (view.averageShare * 100).toFixed(2) + '%' }"></span>
        </span>
        <span class="value" :title="stateText(e) || undefined">
          {{ valueText(e) }}<span v-if="e.value != null && e.unit" class="unit">{{ '\u00a0' + e.unit }}</span>
          <span v-if="e.value == null && stateText(e)" class="visually-hidden">{{ stateText(e) }}</span>
        </span>
      </li>
    </ol>
    <p v-if="view.more > 0 || averageText" class="note">
      <span v-if="averageText" class="avg-legend">{{ averageText }}</span>
      <span v-if="view.more > 0">{{ t('dashboard.ranking.more', { n: view.more }) }}</span>
    </p>
  </div>
</template>

<style scoped>
.ranking {
  width: 100%;
  height: 100%;
  overflow: auto;
  padding: 0.3em 0.5em;
  box-sizing: border-box;
}

ol {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: auto minmax(4em, 30%) 1fr auto;
  column-gap: 0.5em;
  row-gap: 0.3em;
  align-items: center;
}

li {
  display: contents;
}

.rank {
  text-align: right;
  font-variant-numeric: tabular-nums;
  opacity: 0.7;
}

.name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bar {
  position: relative;
  height: 0.9em;
  background: rgba(127, 127, 127, 0.12);
  border-radius: 2px;
}

.fill {
  position: absolute;
  inset: 0 auto 0 0;
  border-radius: 2px;
}

.avg {
  position: absolute;
  top: -0.2em;
  bottom: -0.2em;
  border-left: 2px dashed currentColor;
  opacity: 0.7;
}

.value {
  text-align: right;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.unit {
  opacity: 0.75;
  font-size: 0.9em;
}

.off .name,
.off .value {
  opacity: 0.6;
}

.note {
  margin: 0.4em 0 0;
  font-size: 0.85em;
  opacity: 0.75;
  display: flex;
  gap: 1em;
  flex-wrap: wrap;
}

.avg-legend::before {
  content: '';
  display: inline-block;
  width: 0;
  height: 0.9em;
  margin-right: 0.4em;
  vertical-align: middle;
  border-left: 2px dashed currentColor;
}
</style>
