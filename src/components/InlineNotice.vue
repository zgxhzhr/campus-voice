<script setup lang="ts">
withDefaults(defineProps<{ tone?: 'info' | 'warn' | 'error' }>(), { tone: 'info' })
</script>

<template>
  <p class="notice" :class="`notice--${tone}`" role="status" aria-live="polite">
    <slot />
  </p>
</template>

<style scoped>
.notice {
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  border-left: 2px solid var(--rule-strong);
  background: color-mix(in srgb, var(--ink) 3%, transparent);
  color: var(--ink-soft);
}

.notice--warn {
  border-left-color: var(--amber);
  color: var(--amber);
}

.notice--error {
  border-left-color: var(--seal);
  color: var(--seal);
}
</style>
