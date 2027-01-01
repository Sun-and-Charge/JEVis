<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts" generic="T extends string | number">
/* Design system 11: switches the view of the same content (Tabelle/Diagramm, Monat/Jahr). */
const props = defineProps<{ options: readonly { value: T; label: string }[]; label: string }>()
const model = defineModel<T>({ required: true })
</script>

<template>
  <div class="segmented" role="radiogroup" :aria-label="props.label">
    <button v-for="option in props.options" :key="String(option.value)" type="button" role="radio" class="segmented-option" :aria-checked="model === option.value" :tabindex="model === option.value ? 0 : -1" @click="model = option.value">{{ option.label }}</button>
  </div>
</template>
