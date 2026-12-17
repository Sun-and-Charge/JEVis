<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { SharingPlan, SharingResult } from '../../api/admin'
import { groupedPlanLines, hasRefused, planActionText } from '../../admin/admin'

/*
 * The planned changes of a sharing preview (or of the conversion to areas) and the result after "Übernehmen": one line
 * per change (memberships of one user in one group joined; many owner changes of one group as one line that opens the
 * single objects), warnings, done and failed counts.
 */

const props = defineProps<{
  plan: SharingPlan | null
  result: SharingResult | null
  /** prefix of the heading ids (two of these on one page) */
  idPrefix: string
  planTitle?: string
}>()

const { t } = useI18n()

const doneCount = computed(() => {
  const d = props.result?.done
  return typeof d === 'number' ? d : Array.isArray(d) ? d.length : 0
})
const failedList = computed(() => props.result?.failed ?? [])
const failedText = (f: SharingResult['failed'][number]) => [f.action ? planActionText(f.action, t) : f.text, f.error].filter(Boolean).join(': ')
const lines = computed(() => (props.plan ? groupedPlanLines(props.plan.actions, t) : []))
const refusedAny = computed(() => (props.plan ? hasRefused(props.plan.actions) : false))
/* GRANT: the caller does not hold the right himself (managers cannot give themselves area levels) */
const refusedText = (code: string) => (code === 'GRANT' ? t('admin.sharing.refusedGrant') : t('admin.sharing.refused'))
</script>

<template>
  <section v-if="plan" class="adm-plan" :aria-labelledby="idPrefix + '-plan-title'">
    <h2 :id="idPrefix + '-plan-title'">{{ planTitle ?? t('admin.sharing.planTitle') }}</h2>
    <p v-if="!plan.actions.length" class="muted">{{ t('admin.sharing.nothing') }}</p>
    <ol v-else class="adm-plan-list">
      <li v-for="(line, i) in lines" :key="i" :class="'adm-plan-' + line.type">
        <details v-if="line.items">
          <summary>{{ line.text }}</summary>
          <ul class="adm-plan-items">
            <li v-for="(item, k) in line.items" :key="k">{{ item }}</li>
          </ul>
        </details>
        <template v-else>{{ line.text }}</template>
        <span v-if="line.refused" class="adm-refused">– {{ refusedText(line.refused) }}</span>
      </li>
    </ol>
    <p v-if="refusedAny" class="alert alert-error" role="alert">{{ t('admin.sharing.refusedHint') }}</p>
    <ul v-if="plan.warnings.length" class="edit-warnings adm-warnings">
      <li v-for="(w, i) in plan.warnings" :key="i">{{ w }}</li>
    </ul>
  </section>

  <section v-if="result" class="adm-plan" :aria-labelledby="idPrefix + '-result-title'">
    <h2 :id="idPrefix + '-result-title'">{{ t('admin.sharing.resultTitle') }}</h2>
    <p class="alert" :class="failedList.length ? 'alert-error' : 'alert-ok'" role="status">
      {{ t('admin.sharing.done', doneCount) }}<template v-if="failedList.length"> · {{ t('admin.sharing.failed', failedList.length) }}</template>
    </p>
    <ul v-if="failedList.length" class="adm-plan-list">
      <li v-for="(f, i) in failedList" :key="i">{{ failedText(f) }}</li>
    </ul>
    <ul v-if="result.warnings?.length" class="edit-warnings adm-warnings">
      <li v-for="(w, i) in result.warnings" :key="i">{{ w }}</li>
    </ul>
  </section>
</template>
