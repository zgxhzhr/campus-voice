<script setup lang="ts">
import { computed } from 'vue'
import type { FeedbackStatus } from '@/api/types'
import { STATUS_COLOR, STATUS_LABEL } from '@/api/labels'

const props = withDefaults(
  defineProps<{ status: FeedbackStatus; size?: 'sm' | 'md' }>(),
  { size: 'md' },
)

const color = computed(() => STATUS_COLOR[props.status])
</script>

<template>
  <span class="stamp" :class="`stamp--${size}`" :style="{ '--stamp-color': color }">
    {{ STATUS_LABEL[status] }}
  </span>
</template>

<style scoped>
.stamp {
  display: inline-block;
  padding: 2px 8px;
  border: 1.5px solid var(--stamp-color);
  border-radius: 1px;
  color: var(--stamp-color);
  background: color-mix(in srgb, var(--stamp-color) 7%, transparent);
  font-size: var(--fs-sm);
  line-height: 1.4;
  letter-spacing: 0.08em;
  white-space: nowrap;
  transform: rotate(-2deg);
  user-select: none;
}

.stamp--sm {
  padding: 1px 6px;
  border-width: 1px;
  font-size: var(--fs-xs);
  letter-spacing: 0.05em;
}
</style>
