<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadActionPlans, type Medium } from '../../api/iso'
import { dayText, mediumLabel, mediumOptions, planMediumMatch } from '../../co2/co2'
import { parsePlanMedia, planMediaText, sourceOf, withCo2, withDataMedium, type StoredMedium } from '../../co2/planMedia'
import { useAuthStore } from '../../stores/auth'

/*
 * R17: the attribute "Custom Medium" of an action plan in the object form (docs/CO2-TARGETS.md 4): per medium the
 * "Datenmedium" (empty = matched by name, the match is shown) and the CO₂ factor. When the site's factor table has
 * a factor (GET /web/actionplans: `co2Source.kind === 'TABLE'`) it is shown read-only with its source; otherwise the
 * plan's own value is edited. The edits go into the form's draft (saved with "Speichern"); unknown keys are kept.
 * A text that is not a JSON list (old `;` lists) or the toggle "Als Text bearbeiten" shows the generic editor.
 */

const props = defineProps<{ planId: number; draft: string; disabled: boolean }>()
const emit = defineEmits<{ 'update:draft': [draft: string]; raw: [raw: boolean] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()

const uid = `pm-${Math.random().toString(36).slice(2, 9)}`
const media = computed(() => parsePlanMedia(props.draft))
const served = shallowRef<Medium[] | null>(null)
const co2Texts = ref<Record<number, string>>({})
const co2Problems = ref<Record<number, string>>({})
const options = computed(() => mediumOptions(t))

/* the effective factors and their source (the plan's site table) */
onMounted(async () => {
  try {
    const list = await loadActionPlans(auth.http, locale.value)
    served.value = list.plans?.find((p) => p.id === props.planId)?.media ?? null
  } catch {
    served.value = null
  }
})

const fmt = (v: unknown) => (typeof v === 'number' && Number.isFinite(v) ? new Intl.NumberFormat(locale.value, { maximumFractionDigits: 6, useGrouping: false }).format(v) : '')

/* the inputs keep the typed text; a new draft from outside (reset, reload) resets them */
watch(
  () => props.draft,
  () => {
    const list = media.value ?? []
    const next: Record<number, string> = {}
    list.forEach((m, i) => {
      const own = co2Texts.value[i]
      next[i] = own !== undefined && co2Problems.value[i] ? own : fmt(m.co2)
    })
    co2Texts.value = next
  },
  { immediate: true },
)

const nameOf = (m: StoredMedium) => (typeof m.name === 'string' && m.name ? m.name : typeof m.id === 'string' ? m.id : '')
const dataMediumOf = (m: StoredMedium) => (typeof m.dataMedium === 'string' ? m.dataMedium : '')
const autoText = (m: StoredMedium) => {
  const match = planMediumMatch(nameOf(m))
  return match ? t('planMedia.auto', { medium: mediumLabel(match, t) }) : t('planMedia.autoNone')
}
const table = (m: StoredMedium) => {
  const s = sourceOf(m, served.value)
  return s && s.source.kind === 'TABLE' ? { co2: s.co2, name: s.source.name ?? null, validFrom: s.source.validFrom ?? null, source: s.source.source ?? null } : null
}

function setDataMedium(index: number, value: string) {
  const list = media.value
  if (!list) return
  emit('update:draft', planMediaText(withDataMedium(list, index, value)))
}

function setCo2(index: number, text: string) {
  co2Texts.value = { ...co2Texts.value, [index]: text }
  const list = media.value
  if (!list) return
  const result = withCo2(list, index, text, locale.value)
  if ('problem' in result) {
    co2Problems.value = { ...co2Problems.value, [index]: t(result.problem) }
    return
  }
  const p = { ...co2Problems.value }
  delete p[index]
  co2Problems.value = p
  emit('update:draft', planMediaText(result.media))
}
</script>

<template>
  <fieldset class="obj-plan-media" data-field="Custom Medium">
    <legend>{{ t('planMedia.title') }}</legend>
    <p class="edit-hint">{{ t('planMedia.hint') }}</p>
    <table class="mod-table plan-media-table">
      <thead>
        <tr>
          <th scope="col">{{ t('planMedia.col.name') }}</th>
          <th scope="col">{{ t('planMedia.col.dataMedium') }}</th>
          <th scope="col">{{ t('planMedia.col.co2') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="(m, i) in media ?? []" :key="i" class="plan-medium" :data-id="typeof m.id === 'string' ? m.id : undefined">
          <th scope="row">{{ nameOf(m) }}</th>
          <td>
            <select
              class="plan-data-medium"
              :value="dataMediumOf(m)"
              :disabled="disabled"
              :aria-label="t('planMedia.dataMediumOf', { name: nameOf(m) })"
              @change="setDataMedium(i, ($event.target as HTMLSelectElement).value)"
            >
              <option value="">{{ autoText(m) }}</option>
              <option v-for="o in options" :key="o.value" :value="o.value">{{ o.label }}</option>
            </select>
          </td>
          <td>
            <template v-if="table(m)">
              <span class="plan-co2-table">{{ t('planMedia.fromTable', { value: fmt(table(m)!.co2) || '–' }) }}</span>
              <span class="muted plan-co2-source">
                <template v-if="table(m)!.name">{{ t('planMedia.fromTableName', { name: table(m)!.name }) }}</template>
                <template v-if="table(m)!.validFrom">{{ (table(m)!.name ? ', ' : '') + t('planMedia.fromTableDate', { date: dayText(table(m)!.validFrom!.slice(0, 10), locale) }) }}</template>
                <template v-if="table(m)!.source">{{ ' · ' + t('planMedia.fromTableSource', { source: table(m)!.source }) }}</template>
              </span>
            </template>
            <template v-else>
              <input
                :id="uid + '-co2-' + i"
                type="text"
                inputmode="decimal"
                class="num plan-co2"
                :value="co2Texts[i] ?? ''"
                :disabled="disabled"
                :aria-label="t('planMedia.co2Of', { name: nameOf(m) })"
                :aria-invalid="co2Problems[i] ? 'true' : undefined"
                :aria-describedby="co2Problems[i] ? uid + '-co2e-' + i : undefined"
                @input="setCo2(i, ($event.target as HTMLInputElement).value)"
              />
              <span v-if="co2Problems[i]" :id="uid + '-co2e-' + i" class="iso-field-error" role="alert">{{ co2Problems[i] }}</span>
            </template>
          </td>
        </tr>
      </tbody>
    </table>
    <button type="button" class="btn-link plan-media-raw" @click="emit('raw', true)">{{ t('planMedia.rawToggle') }}</button>
  </fieldset>
</template>

<style scoped>
.obj-plan-media {
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  padding: 0.5rem 0.75rem 0.75rem;
  margin: 0.75rem 0;
}
.obj-plan-media select {
  font: inherit;
  font-size: var(--font-base);
  padding: 0.4rem 0.5rem;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-md);
  background: var(--surface);
  color: var(--text);
}
.plan-co2 {
  width: 8rem;
}
.plan-co2-source {
  display: block;
  font-size: 0.85em;
}
</style>
