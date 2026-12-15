<script setup lang="ts">
defineProps<{ label: string }>()
</script>

<template>
  <div class="fr">
    <div class="fr__label">{{ label }}</div>
    <div class="fr__value"><slot /></div>
  </div>
</template>

<style scoped>
.fr {
  display: grid;
  grid-template-columns: 84px 1fr;
  gap: var(--sp-3);
  padding: var(--sp-3) 0;
  border-bottom: 1px solid var(--rule);
  align-items: baseline;
}

.fr:last-child {
  border-bottom: 0;
}

.fr__label {
  font-size: var(--fs-xs);
  color: var(--ink-faint);
  letter-spacing: 0.04em;
}

.fr__value {
  min-width: 0;
}

@media (max-width: 480px) {
  .fr {
    grid-template-columns: 72px 1fr;
    gap: var(--sp-2);
  }
}
</style>
