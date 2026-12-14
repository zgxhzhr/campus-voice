<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { studentApi } from '@/api'
import type { Feedback } from '@/api/types'
import { CATEGORY_LABEL, fromNow } from '@/api/labels'
import StampBadge from '@/components/StampBadge.vue'
import EmptyState from '@/components/EmptyState.vue'
import InlineNotice from '@/components/InlineNotice.vue'

const route = useRoute()
const rows = ref<Feedback[]>([])
const loading = ref(true)
const error = ref('')
const flash = ref(route.query.submitted === '1')

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await studentApi.mine()
    rows.value = res.records
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="enter">
    <div class="mine__head">
      <h1 class="display">我的意见</h1>
      <RouterLink to="/" class="mine__link">再提一条</RouterLink>
    </div>
    <p class="lede mine__lede">用同一个邮箱验证后就能看到这里。</p>

    <InlineNotice v-if="flash" tone="info">已提交。处理进度会显示在下面。</InlineNotice>
    <InlineNotice v-if="error" tone="error">{{ error }}</InlineNotice>

    <p v-if="loading" class="faint mine__loading">正在加载…</p>

    <EmptyState
      v-else-if="rows.length === 0"
      title="还没有提过意见"
      hint="提一条试试，30 秒就够。"
    >
      <RouterLink to="/" class="btn btn-primary">去提一条</RouterLink>
    </EmptyState>

    <ul v-else class="list">
      <li v-for="item in rows" :key="item.id">
        <RouterLink :to="`/mine/${item.id}`" class="list__row">
          <span class="list__title">{{ item.title }}</span>
          <span class="list__meta">
            <StampBadge :status="item.status" size="sm" />
            <span>{{ CATEGORY_LABEL[item.category] }}</span>
            <span>{{ fromNow(item.createdAt) }}</span>
          </span>
        </RouterLink>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.mine__head {
  display: flex;
  align-items: baseline;
  gap: var(--sp-3);
}

.mine__link {
  font-size: var(--fs-sm);
  margin-left: auto;
}

.mine__lede {
  margin-top: var(--sp-2);
  font-size: var(--fs-sm);
}

.mine__loading {
  margin-top: var(--sp-6);
}

.list {
  list-style: none;
  margin: var(--sp-5) 0 0;
  padding: 0;
  border-top: 1px solid var(--rule);
}

.list li {
  border-bottom: 1px solid var(--rule);
}

.list__row {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: var(--sp-4) 0;
  color: var(--ink);
  border-bottom: 0;
}

.list__row:hover .list__title {
  text-decoration: underline;
  text-underline-offset: 3px;
}

.list__title {
  font-size: var(--fs-body);
}

.list__meta {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--ink-faint);
}
</style>
