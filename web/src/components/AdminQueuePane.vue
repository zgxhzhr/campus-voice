<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElOption, ElPagination, ElSelect } from 'element-plus'
import { adminApi } from '@/api'
import type { AdminFeedbackQuery, Feedback, StatsOverview } from '@/api/types'
import { EMOTION_OPTIONS, STATUS_OPTIONS, fromNow, tagName, tagOptions } from '@/api/labels'
import StampBadge from './StampBadge.vue'
import EmptyState from './EmptyState.vue'
import InlineNotice from './InlineNotice.vue'

const route = useRoute()
const router = useRouter()

const filters = ref<{ tagId?: number; status: string; emotion: string }>({
  tagId: undefined,
  status: '',
  emotion: '',
})
const rows = ref<Feedback[]>([])
const total = ref(0)
const page = ref(1)
const size = 10
const loading = ref(false)
const error = ref('')
const stats = ref<StatsOverview | null>(null)
const tags = tagOptions
const negativeCount = computed(
  () => stats.value?.byEmotion?.NEGATIVE ?? stats.value?.emotion_NEGATIVE ?? 0,
)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const query: AdminFeedbackQuery = { page: page.value, size }
    if (typeof filters.value.tagId === 'number') query.tagId = filters.value.tagId
    if (filters.value.status) query.status = filters.value.status
    if (filters.value.emotion) query.emotion = filters.value.emotion
    const res = await adminApi.list(query)
    rows.value = res.records
    total.value = res.total
  } catch (e) {
    error.value = e instanceof Error ? e.message : '列表加载失败'
  } finally {
    loading.value = false
  }
}

async function loadStats() {
  try {
    stats.value = await adminApi.stats()
  } catch {
    stats.value = null
  }
}

function open(item: Feedback) {
  void router.push({ name: 'admin-dossier', params: { id: item.id } })
}

function isActive(id: number): boolean {
  return String(route.params.id || '') === String(id)
}

function onExternalChange() {
  void load()
  void loadStats()
}

watch(
  [() => filters.value.tagId, () => filters.value.status, () => filters.value.emotion],
  () => {
    if (page.value !== 1) page.value = 1
    else void load()
  },
)

watch(page, () => void load())

onMounted(() => {
  void load()
  void loadStats()
  window.addEventListener('cv:feedback-changed', onExternalChange)
})

onUnmounted(() => window.removeEventListener('cv:feedback-changed', onExternalChange))
</script>

<template>
  <aside class="queue">
    <div class="queue__stats">
      <span class="queue__stat">
        <b class="num">{{ stats?.total ?? '—' }}</b>
        <span>条意见</span>
      </span>
      <span class="queue__stat">
        <b class="num">{{ negativeCount }}</b>
        <span>条负面</span>
      </span>
      <span class="queue__stat">
        <b class="num">{{ stats?.avgProcessHours ?? '—' }}</b>
        <span>小时平均</span>
      </span>
    </div>

    <div class="queue__filters">
      <ElSelect v-model="filters.tagId" size="small" placeholder="分类" clearable>
        <ElOption v-for="o in tags" :key="o.id" :label="o.name" :value="o.id" />
      </ElSelect>
      <ElSelect v-model="filters.status" size="small" placeholder="状态" clearable>
        <ElOption v-for="o in STATUS_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
      </ElSelect>
      <ElSelect v-model="filters.emotion" size="small" placeholder="情绪" clearable>
        <ElOption v-for="o in EMOTION_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
      </ElSelect>
    </div>

    <InlineNotice v-if="error" tone="error">{{ error }}</InlineNotice>

    <div class="queue__list">
      <p v-if="loading && rows.length === 0" class="queue__hint">正在加载…</p>
      <EmptyState
        v-else-if="!loading && rows.length === 0"
        title="这个筛选下没有意见"
        hint="放宽筛选条件试试。"
      />
      <button
        v-for="item in rows"
        :key="item.id"
        type="button"
        class="qrow"
        :class="{
          'qrow--active': isActive(item.id),
          'qrow--negative': item.emotion === 'NEGATIVE',
        }"
        @click="open(item)"
      >
        <span class="qrow__title">{{ item.title }}</span>
          <span class="qrow__meta">
            <StampBadge :status="item.status" size="sm" />
            <span>{{ tagName(item.tagId) }}</span>
            <span>{{ fromNow(item.createdAt) }}</span>
          </span>
          <span v-if="(item.urgeCount ?? 0) > 0 || (item.commentCount ?? 0) > 0" class="qrow__hot num">
            代催 {{ item.urgeCount ?? 0 }} · 评论 {{ item.commentCount ?? 0 }}
          </span>
      </button>
    </div>

    <div v-if="total > size" class="queue__pager">
      <ElPagination
        v-model:current-page="page"
        small
        background
        layout="prev, pager, next"
        :total="total"
        :page-size="size"
      />
    </div>
  </aside>
</template>

<style scoped>
.queue {
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-right: 1px solid var(--rule);
  background: var(--paper);
}

.queue__stats {
  display: flex;
  gap: var(--sp-4);
  padding: var(--sp-3) var(--sp-4);
  border-bottom: 1px solid var(--rule);
}

.queue__stat {
  display: flex;
  flex-direction: column;
  font-size: var(--fs-xs);
  color: var(--ink-faint);
  line-height: 1.4;
}

.queue__stat b {
  font-size: 18px;
  color: var(--ink);
  font-weight: 600;
}

.queue__filters {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: var(--sp-2);
  padding: var(--sp-3) var(--sp-4);
  border-bottom: 1px solid var(--rule);
}

.queue__list {
  flex: 1;
  overflow-y: auto;
  min-height: 0;
}

.queue__hint {
  padding: var(--sp-5) var(--sp-4);
  font-size: var(--fs-sm);
  color: var(--ink-faint);
}

.qrow {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
  padding: var(--sp-3) var(--sp-4);
  text-align: left;
  background: transparent;
  border: 0;
  border-bottom: 1px solid var(--rule);
  border-left: 3px solid transparent;
}

.qrow:hover {
  background: color-mix(in srgb, var(--ink) 3%, transparent);
}

.qrow--active {
  background: var(--paper-raised);
  border-left-color: var(--ink);
}

.qrow--negative {
  border-left-color: var(--seal);
}

.qrow--negative.qrow--active {
  border-left-color: var(--seal);
}

.qrow__title {
  font-size: var(--fs-body);
  line-height: 1.45;
  color: var(--ink);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.qrow__meta {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--ink-faint);
}

.qrow__hot {
  font-size: var(--fs-xs);
  color: var(--seal);
}

.queue__pager {
  padding: var(--sp-3) var(--sp-4);
  border-top: 1px solid var(--rule);
}

:deep(.el-select) {
  width: 100%;
}

@media (max-width: 767px) {
  .queue__stats {
    flex-wrap: wrap;
  }
}

@media (max-width: 719px) {
  .queue {
    border-right: 0;
  }
}
</style>
