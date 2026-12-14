<script setup lang="ts">
defineProps<{ title: string; hint?: string }>()
</script>

<template>
  <div class="empty">
    <p class="empty__title">{{ title }}</p>
    <p v-if="hint" class="empty__hint">{{ hint }}</p>
    <div v-if="$slots.default" class="empty__action">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.empty {
  padding: var(--sp-8) var(--sp-4);
  text-align: center;
}

.empty__title {
  font-family: var(--font-display);
  font-size: var(--fs-title);
  color: var(--ink);
}

.empty__hint {
  margin-top: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--ink-soft);
}

.empty__action {
  margin-top: var(--sp-5);
}
</style>
