<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Design system 10: count above a table: "19 Einträge" / "9 von 19 Einträgen". */
import { useI18n } from 'vue-i18n'
const props = defineProps<{ shown: number; total: number }>()
const { t } = useI18n()
</script>

<template>
  <p class="table-count" role="status">{{ props.shown === props.total ? t('page.count', props.total) : t('page.countOf', { shown: props.shown, total: props.total }) }}</p>
</template>
