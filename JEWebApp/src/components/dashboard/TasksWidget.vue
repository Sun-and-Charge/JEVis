<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { TaskItem, WidgetConfig, WidgetData } from '../../api/dashboard'
import type { WidgetContext } from '../../dashboard/context'
import { taskList, taskRoute, tasksConfig } from '../../dashboard/tasks'
import { formatLocalDate } from '../../modules/dates'

/**
 * Tasks widget (tender point 05): open entries of the chosen modules (actions, nonconformities, maintenance,
 * appointments, reading rounds) as the server lists them, overdue ones first; a click opens the entry in its module.
 */
const props = defineProps<{ widget: WidgetConfig; data: WidgetData | undefined; ctx: WidgetContext }>()
const { t, te } = useI18n()

const cfg = computed(() => tasksConfig(props.widget.config))
const list = computed(() => taskList(props.data))

function kindLabel(item: TaskItem): string {
  const key = 'dashboard.tasks.kinds.' + String(item.kind).toUpperCase()
  return te(key) ? t(key) : String(item.kind)
}

function dueText(item: TaskItem): string {
  if (!item.due) return t('dashboard.tasks.noDue')
  const date = formatLocalDate(item.due, props.ctx.locale)
  return item.overdue ? t('dashboard.tasks.overdueSince', { date }) : t('dashboard.tasks.dueOn', { date })
}

const title = (item: TaskItem) => [item.number, item.title].filter((s) => s).join(' ')
</script>

<template>
  <div class="tasks">
    <p v-if="!list.items.length" class="empty">{{ data ? t('dashboard.tasks.empty') : '' }}</p>
    <ul v-else :aria-label="widget.title || t('dashboard.tasks.label')">
      <li v-for="item in list.items" :key="item.kind + '-' + item.id" :class="{ overdue: item.overdue }">
        <component
          :is="taskRoute(item) && !ctx.editing ? 'RouterLink' : 'div'"
          :to="taskRoute(item) ?? undefined"
          class="task"
        >
          <span class="kind" :class="'k-' + String(item.kind).toLowerCase()">{{ kindLabel(item) }}</span>
          <span class="title">{{ title(item) }}<span v-if="item.detail" class="detail"> · {{ item.detail }}</span></span>
          <span class="meta">
            <span class="due">{{ dueText(item) }}</span>
            <span v-if="cfg.showSite && item.site?.name"> · {{ item.site.name }}</span>
            <span v-if="cfg.showResponsible && item.responsible"> · {{ t('dashboard.tasks.responsible', { name: item.responsible }) }}</span>
          </span>
        </component>
      </li>
    </ul>
    <p v-if="list.more > 0" class="more">{{ t('dashboard.tasks.more', { n: list.more }) }}</p>
  </div>
</template>

<style scoped>
.tasks {
  width: 100%;
  height: 100%;
  overflow: auto;
  padding: 0.25em 0.4em;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
}

ul {
  list-style: none;
  margin: 0;
  padding: 0;
}

li + li {
  border-top: 1px solid rgba(127, 127, 127, 0.25);
}

.task {
  display: grid;
  grid-template-columns: auto 1fr;
  column-gap: 0.5em;
  padding: 0.3em 0.1em;
  color: inherit;
  text-decoration: none;
}

a.task:hover .title,
a.task:focus-visible .title {
  text-decoration: underline;
}

.kind {
  grid-row: span 2;
  align-self: start;
  font-size: 0.75em;
  padding: 0.1em 0.45em;
  border-radius: 0.8em;
  background: rgba(127, 127, 127, 0.15);
  white-space: nowrap;
}

.title {
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
}

.detail {
  font-weight: normal;
}

.meta {
  font-size: 0.85em;
  opacity: 0.8;
}

.overdue .due {
  color: var(--error, #b3261e);
  font-weight: 600;
  opacity: 1;
}

.overdue .meta {
  opacity: 1;
}

.empty,
.more {
  margin: 0.3em 0.1em;
  font-size: 0.9em;
  opacity: 0.75;
}
</style>
