<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ValueMark } from '../../api/analysis'
import { isEstimated, markTag } from '../../analysis/marks'
import '../../styles/marks.css'

/* R12: tag "geschätzt 38 %" of an estimated value (or "markiert"); the full text is the title and, for screen readers, part of the tag. */

/* `scaled`: size relative to the text around (dashboard widgets scale their fonts) */
const props = defineProps<{ mark: ValueMark; scaled?: boolean }>()
const { t, locale } = useI18n()
const label = computed(() => markTag(props.mark, locale.value, t))
</script>

<template>
  <span class="est-tag" :class="{ 'is-marked': !isEstimated(mark), 'is-scaled': scaled }" :title="mark.text">{{ label }}<span class="visually-hidden">: {{ mark.text }}</span></span>
</template>
