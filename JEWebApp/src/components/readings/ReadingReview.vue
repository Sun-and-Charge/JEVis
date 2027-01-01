<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  loadReview,
  REVIEW_COMMENT_MAX,
  REVIEW_DAYS,
  REVIEW_DEFAULT_DAYS,
  reviewReading,
  type ReadingMeter,
  type ReviewAction,
  type ReviewItem,
} from '../../api/readings'
import { useBusy, writeErrorKind, writeErrorText } from '../../edit/edit'
import { useLoader } from '../../iso/useLoader'
import { formatLocal } from '../../modules/dates'
import { useNarrow } from '../../modules/useNarrow'
import { exchangeRow, formatRange, formatReading, formatReadingTime, userNote, type ReadingSavedEvent } from '../../readings/readings'
import {
  commentProblem,
  exchangePrefill,
  exchangeMeterOf,
  issueClass,
  reviewActions,
  reviewMeter,
  reviewRowClass,
} from '../../readings/review'
import { reviewName } from '../../readings/registers'
import { useAuthStore } from '../../stores/auth'
import { useNavigationStore } from '../../stores/navigation'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EmptyState from '../page/EmptyState.vue'
import ErrorState from '../page/ErrorState.vue'
import InfoStrip from '../page/InfoStrip.vue'
import LoadingState from '../page/LoadingState.vue'
import PageToolbar from '../page/PageToolbar.vue'
import StatusBadge from '../page/StatusBadge.vue'
import TableCount from '../page/TableCount.vue'
import type { BadgeVariant } from '../page/badge'
import MeterExchangeDialog from '../registers/MeterExchangeDialog.vue'
import ReadingPanel from './ReadingPanel.vue'
import '../../styles/readings.css'
import '../../styles/corrections.css'

/*
 * Review of contradictory readings (E8.5), the third view of the reading page: samples of the last 90 / 365 / 1095
 * days that go backwards on a counter, are far from the expected value or break a limit. Per item: "Korrigieren"
 * (the reading panel with the time fixed, saved with confirm), "Zählerwechsel" (E5 dialog prefilled with the item's
 * time and value as the new meter's first reading), "Bestätigen" (note "Ablesung geprüft") and "Ignorieren" (the
 * value is removed from the row and kept as a note). The list and the navigation badge reload after each action.
 * R11: "Ignorieren" changes a value: its comment is the required "Grund der Korrektur".
 * Design system 5: the readings of the page's site (slot "site": its site select first in the toolbar); readings
 * without a site are always listed.
 */

const props = defineProps<{
  /** the meters of the reading list (mode, time zone and last readings for the correction panel) */
  meters: readonly ReadingMeter[]
  /** the site of the reading page; null = all readings */
  site?: number | null
}>()
const emit = defineEmits<{ count: [n: number]; changed: [] }>()

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const nav = useNavigationStore()
const narrow = useNarrow()

const days = ref<number>(REVIEW_DEFAULT_DAYS)
const { data, state, reload } = useLoader(() => loadReview(auth.http, locale.value, days.value))
watch([locale, days], () => reload())
watch(data, (d) => {
  if (d) emit('count', typeof d.count === 'number' ? d.count : d.items.length)
})

const message = ref<{ ok: boolean; text: string } | null>(null)

/* ---- readings of the page's site ---- */
const list = computed(() => (data.value?.items ?? []).filter((i) => props.site == null || !i.site || i.site.id === props.site))

/* ---- after an action: the list, the navigation badge and the reading list ---- */
async function done(text: string) {
  message.value = { ok: true, text }
  void nav.load()
  emit('changed')
  await reload()
}

/* ---- Korrigieren ---- */
const correcting = shallowRef<ReviewItem | null>(null)
const correctMeter = computed(() => (correcting.value ? reviewMeter(correcting.value, props.meters) : null))
const correction = computed(() => {
  const i = correcting.value
  /* R05: a register's sample is corrected in its row */
  return i ? { timestamp: i.timestamp, value: i.value, previous: i.previous, expected: i.expected, ...(i.register ? { row: i.row.id } : {}) } : null
})

function correct(item: ReviewItem) {
  message.value = null
  correcting.value = item
}

async function onCorrected(e: ReadingSavedEvent) {
  correcting.value = null
  const value = formatReading(e.result.value, e.meter, locale.value)
  const time = formatReadingTime(e.result.timestamp, e.meter, locale.value)
  await done(t(e.photoSkipped ? 'readings.savedNoPhoto' : 'readings.review.corrected', { name: e.meter.name, value, time }))
}

/* ---- Zählerwechsel ---- */
const exchanging = shallowRef<ReviewItem | null>(null)
const exchangeMeter = computed(() => (exchanging.value ? exchangeRow(exchangeMeterOf(exchanging.value, props.meters)) : null))
const exchangePrefilled = computed(() => (exchanging.value ? exchangePrefill(exchanging.value, locale.value) : null))
const exchangeInitial = computed(() => (exchangePrefilled.value ? { when: exchangePrefilled.value.when, newReading: exchangePrefilled.value.newReading } : null))
const exchangeInitialRegisters = computed(() => exchangePrefilled.value?.registers ?? null)

function exchange(item: ReviewItem) {
  message.value = null
  exchanging.value = item
}

async function onExchanged(time: string) {
  exchanging.value = null
  await done(t('registerEdit.exchange.saved', { time: formatLocal(time, locale.value) }))
}

/* ---- Bestätigen / Ignorieren ---- */
const deciding = shallowRef<{ item: ReviewItem; action: ReviewAction } | null>(null)
const comment = ref('')
const commentError = ref<string | null>(null)
const decideError = ref<string | null>(null)
const { busy, run } = useBusy()

function decide(item: ReviewItem, action: ReviewAction) {
  message.value = null
  comment.value = ''
  commentError.value = null
  decideError.value = null
  deciding.value = { item, action }
}

function cancelDecide() {
  if (!busy.value) deciding.value = null
}

async function confirmDecide() {
  const d = deciding.value
  if (!d) return
  decideError.value = null
  const problem = commentProblem(comment.value, REVIEW_COMMENT_MAX)
  commentError.value = problem
    ? t('readings.review.comment.' + problem, { max: REVIEW_COMMENT_MAX })
    : d.action === 'IGNORE' && !comment.value.trim()
      ? t('corrections.reason.required')
      : null
  if (commentError.value) {
    document.getElementById(id('comment'))?.focus()
    return
  }
  const { item, action } = d
  const text = comment.value.trim()
  await run(async () => {
    try {
      await reviewReading(
        auth.http,
        item.meterId,
        {
          timestamp: item.timestamp,
          action,
          comment: text || null,
          ...(typeof item.value === 'number' ? { value: item.value } : {}),
          /* R05: the register of the item */
          ...(item.register ? { row: item.row.id } : {}),
        },
        locale.value,
      )
    } catch (e) {
      const kind = writeErrorKind(e)
      if (kind === 'conflict' || kind === 'notFound') {
        /* the value changed or is gone since it was listed: show the current list */
        deciding.value = null
        message.value = { ok: false, text: t(kind === 'conflict' ? 'readings.review.conflict' : 'readings.review.gone', { name: itemName(item) }) }
        await reload()
        return
      }
      decideError.value = writeErrorText(e, t)
      return
    }
    deciding.value = null
    const args = { name: itemName(item), value: valueText(item), time: timeText(item) }
    await done(t(action === 'CONFIRM' ? 'readings.review.confirmed' : 'readings.review.ignored', args))
  })
}

const decideTitle = computed(() => (deciding.value?.action === 'IGNORE' ? t('readings.review.ignoreTitle') : t('readings.review.confirmTitle')))
const decideMessage = computed(() => {
  const d = deciding.value
  if (!d) return ''
  const args = { name: itemName(d.item), value: valueText(d.item), time: timeText(d.item) }
  return d.action === 'IGNORE' ? t('readings.review.ignoreQuestion', args) : t('readings.review.confirmQuestion', args)
})

/* ---- texts ---- */
/* the meter of the reading list for the formatting (decimals, mode, time zone), else one built from the item */
const meterOf = (item: ReviewItem) => reviewMeter(item, props.meters)
const valueText = (item: ReviewItem) => formatReading(item.value, meterOf(item), locale.value)
const timeText = (item: ReviewItem) => formatReadingTime(item.timestamp, meterOf(item), locale.value)
const previousText = (item: ReviewItem) => (item.previous ? formatReading(item.previous.value, meterOf(item), locale.value) : '')
const previousTime = (item: ReviewItem) => (item.previous ? formatReadingTime(item.previous.timestamp, meterOf(item), locale.value) : '')
const rangeText = (item: ReviewItem) => (item.expected ? formatRange(item.expected, meterOf(item), locale.value) : '')
const noteText = (item: ReviewItem) => userNote(item)
const issueText = (issue: string) => (te('readings.review.issue.' + issue) ? t('readings.review.issue.' + issue) : issue)
const daysText = (n: number) => t('readings.review.days.' + n)
const itemKey = (item: ReviewItem) => `${item.meterId}@${item.row?.id ?? ''}@${item.timestamp}`
/* R05: "Hauptzähler · NT" for a register's item */
const itemName = (item: ReviewItem) => reviewName(item)
const label = (key: string, item: ReviewItem) => t('readings.review.' + key + 'Label', { name: itemName(item), time: timeText(item) })
const emptyText = computed(() => (data.value?.items.length ? t('readings.review.emptySite') : t('readings.review.empty', { days: daysText(days.value) })))
/* issues (design system 11): counter going backwards error, far from expected / limit warn */
const ISSUE_VARIANTS: Record<string, BadgeVariant> = { COUNTER_DECREASE: 'error', FAR_FROM_EXPECTED: 'warn', LIMIT: 'warn' }
const issueVariant = (issue: string) => ISSUE_VARIANTS[issue] ?? 'neutral'
const id = (suffix: string) => `rd-review-${suffix}`
</script>

<template>
  <div class="rd-review">
    <p class="muted rd-review-intro">{{ t('readings.review.intro') }}</p>
    <p v-if="message" class="alert edit-result rd-message" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">
      {{ message.text }}
    </p>
    <LoadingState v-if="state === 'loading' && !data" />
    <ErrorState v-else-if="state === 'error' && !data" @retry="reload">{{ t('modules.loadError') }}</ErrorState>

    <template v-if="data">
      <div>
        <PageToolbar :label="t('modules.filters')" class="rd-filters">
          <slot name="site" />
          <div class="control">
            <label :for="id('days')">{{ t('readings.review.period') }}</label>
            <select :id="id('days')" v-model.number="days">
              <option v-for="n in REVIEW_DAYS" :key="n" :value="n">{{ daysText(n) }}</option>
            </select>
          </div>
        </PageToolbar>

        <InfoStrip v-if="data.truncated" variant="warn" class="rd-review-truncated">{{ t('readings.review.truncated', { n: data.items.length }) }}</InfoStrip>
        <TableCount v-if="list.length" :shown="list.length" :total="list.length" />

        <EmptyState v-if="!list.length" class="rd-review-empty">{{ emptyText }}</EmptyState>

        <ul v-else-if="narrow" class="mod-cards rd-cards rd-review-cards">
          <li v-for="item in list" :key="itemKey(item)" class="mod-card rd-card rd-review-card" :class="reviewRowClass(item)">
            <div class="rd-card-head">
              <h2>
                {{ item.meterName }}<span v-if="item.register" class="rd-review-register">{{ item.register.name }}<template v-if="item.register.code"> ({{ item.register.code }})</template></span>
              </h2>
            </div>
            <div class="rd-issues">
              <StatusBadge v-for="issue in item.issues" :key="issue" class="rd-issue" :class="issueClass(issue)" :variant="issueVariant(issue)">{{ issueText(issue) }}</StatusBadge>
            </div>
            <dl class="mod-dl">
              <dt>{{ t('readings.review.col.time') }}</dt>
              <dd>{{ timeText(item) }}</dd>
              <dt>{{ t('readings.review.col.value') }}</dt>
              <dd class="rd-review-value">{{ valueText(item) }}</dd>
              <template v-if="item.previous">
                <dt>{{ t('readings.review.col.previous') }}</dt>
                <dd>{{ previousText(item) }} <span class="muted">· {{ previousTime(item) }}</span></dd>
              </template>
              <template v-if="item.expected">
                <dt>{{ t('readings.review.col.expected') }}</dt>
                <dd>{{ rangeText(item) }}</dd>
              </template>
              <template v-if="noteText(item)">
                <dt>{{ t('readings.note.label') }}</dt>
                <dd class="rd-note">{{ noteText(item) }}</dd>
              </template>
            </dl>
            <div class="rd-round-actions rd-review-actions">
              <button v-if="reviewActions(item).correct" type="button" class="btn btn-primary rd-review-correct" :aria-label="label('correct', item)" @click="correct(item)">
                {{ t('readings.review.correct') }}
              </button>
              <button v-if="reviewActions(item).exchange" type="button" class="btn btn-secondary rd-review-exchange" :aria-label="label('exchange', item)" @click="exchange(item)">
                {{ t('registerEdit.exchange.action') }}
              </button>
              <button v-if="reviewActions(item).confirm" type="button" class="btn btn-secondary rd-review-confirm" :aria-label="label('confirm', item)" @click="decide(item, 'CONFIRM')">
                {{ t('readings.review.confirm') }}
              </button>
              <button v-if="reviewActions(item).ignore" type="button" class="btn btn-danger rd-review-ignore" :aria-label="label('ignore', item)" @click="decide(item, 'IGNORE')">
                {{ t('readings.review.ignore') }}
              </button>
            </div>
          </li>
        </ul>

        <div v-else class="mod-table-wrap">
          <table class="mod-table rd-table rd-review-table">
            <caption class="visually-hidden">{{ t('readings.views.review') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('readings.col.meter') }}</th>
                <th scope="col">{{ t('readings.review.col.time') }}</th>
                <th scope="col" class="num">{{ t('readings.review.col.value') }}</th>
                <th scope="col" class="num">{{ t('readings.review.col.previous') }}</th>
                <th scope="col">{{ t('readings.review.col.expected') }}</th>
                <th scope="col">{{ t('readings.review.col.issues') }}</th>
                <th scope="col">{{ t('readings.note.label') }}</th>
                <th scope="col"><span class="visually-hidden">{{ t('readings.col.action') }}</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in list" :key="itemKey(item)" class="mod-row rd-row rd-review-row" :class="reviewRowClass(item)">
                <td class="iso-text">
                  <strong class="rd-round-name rd-review-meter">{{ item.meterName }}</strong>
                  <span v-if="item.register" class="rd-review-register">{{ item.register.name }}<template v-if="item.register.code"> ({{ item.register.code }})</template></span>
                </td>
                <td class="nowrap">{{ timeText(item) }}</td>
                <td class="num nowrap rd-review-value">{{ valueText(item) }}</td>
                <td class="num nowrap">
                  {{ previousText(item) }}
                  <span v-if="item.previous" class="rd-round-sub">{{ previousTime(item) }}</span>
                </td>
                <td class="rd-review-range">{{ rangeText(item) }}</td>
                <td>
                  <div class="rd-issues">
                    <StatusBadge v-for="issue in item.issues" :key="issue" class="rd-issue" :class="issueClass(issue)" :variant="issueVariant(issue)">{{ issueText(issue) }}</StatusBadge>
                  </div>
                </td>
                <td class="iso-text rd-note">{{ noteText(item) }}</td>
                <td class="rd-action-col">
                  <div class="rd-round-btns">
                    <button v-if="reviewActions(item).correct" type="button" class="btn btn-secondary btn-sm rd-review-correct" :aria-label="label('correct', item)" @click="correct(item)">
                      {{ t('readings.review.correct') }}
                    </button>
                    <button v-if="reviewActions(item).exchange" type="button" class="btn btn-secondary btn-sm rd-review-exchange" :aria-label="label('exchange', item)" @click="exchange(item)">
                      {{ t('registerEdit.exchange.action') }}
                    </button>
                    <button v-if="reviewActions(item).confirm" type="button" class="btn btn-secondary btn-sm rd-review-confirm" :aria-label="label('confirm', item)" @click="decide(item, 'CONFIRM')">
                      {{ t('readings.review.confirm') }}
                    </button>
                    <button
                      v-if="reviewActions(item).ignore"
                      type="button"
                      class="btn btn-danger btn-sm rd-review-ignore"
                      :aria-label="label('ignore', item)"
                      @click="decide(item, 'IGNORE')"
                    >
                      {{ t('readings.review.ignore') }}
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </template>

    <ReadingPanel v-if="correcting && correctMeter" :key="itemKey(correcting)" :meter="correctMeter" :correction="correction" @close="correcting = null" @saved="onCorrected" @changed="reload" />
    <MeterExchangeDialog
      v-if="exchanging && exchangeMeter"
      :row="exchangeMeter"
      :initial="exchangeInitial"
      :initial-registers="exchangeInitialRegisters"
      @close="exchanging = null" @saved="onExchanged" />
    <ConfirmDialog
      v-if="deciding"
      :title="decideTitle"
      :message="decideMessage"
      :confirm-label="deciding.action === 'IGNORE' ? t('readings.review.ignore') : t('readings.review.confirm')"
      :busy="busy"
      :error="decideError"
      :danger="deciding.action === 'IGNORE'"
      :confirm-disabled="deciding.action === 'IGNORE' && !comment.trim()"
      @confirm="confirmDecide"
      @cancel="cancelDecide"
    >
      <p v-if="deciding.action === 'IGNORE'" class="alert alert-error rd-review-ignore-note">{{ t('readings.review.ignoreNote') }}</p>
      <div class="edit-field rd-review-comment">
        <label v-if="deciding.action === 'IGNORE'" :for="id('comment')">
          {{ t('corrections.reason.label') }} <span class="corr-required" aria-hidden="true">*</span>
        </label>
        <label v-else :for="id('comment')">{{ t('readings.review.comment.label') }}</label>
        <textarea
          :id="id('comment')"
          v-model="comment"
          rows="3"
          :maxlength="REVIEW_COMMENT_MAX"
          :placeholder="deciding.action === 'IGNORE' ? t('readings.review.comment.ignorePlaceholder') : t('readings.review.comment.placeholder')"
          :disabled="busy"
          :required="deciding.action === 'IGNORE'"
          :aria-required="deciding.action === 'IGNORE' ? 'true' : undefined"
          :aria-invalid="commentError ? 'true' : undefined"
          :aria-describedby="commentError ? id('comment-err') : undefined"
          @input="commentError = null"
        ></textarea>
        <p v-if="commentError" :id="id('comment-err')" class="iso-field-error">{{ commentError }}</p>
      </div>
    </ConfirmDialog>
  </div>
</template>
