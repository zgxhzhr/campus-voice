<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { studentApi } from '@/api'
import type { FeedbackSquareItem, FeedbackStatus } from '@/api/types'
import {
  SQUARE_STATUS_OPTIONS,
  emotionName,
  fromNow,
  loadTags,
  tagName,
  tagOptions,
} from '@/api/labels'
import { errorMessage, handleStudentForbidden } from '@/utils/errors'
import StampBadge from '@/components/StampBadge.vue'
import EmptyState from '@/components/EmptyState.vue'
import InlineNotice from '@/components/InlineNotice.vue'

const router = useRouter()
const route = useRoute()
const missingNotice = ref(route.query.missing === '1')
const size = 10
const rows = ref<FeedbackSquareItem[]>([])
const total = ref(0)
const pages = ref(0)
const page = ref(1)
const loading = ref(true)
const error = ref('')
const actionError = ref('')
const urgingId = ref<number | null>(null)
const tags = tagOptions
const filters = ref<{ tagId: number | null; status: string; sort: 'hot' | 'latest' }>({
  tagId: null,
  status: '',
  sort: 'hot',
})

const INTERACTABLE: FeedbackStatus[] = ['PENDING', 'HANDLING', 'REPLIED']

function canUrge(item: FeedbackSquareItem): boolean {
  return !item.mine && !item.urgedByMe && INTERACTABLE.includes(item.status)
}

function excerpt(text: string): string {
  const s = (text || '').replace(/\s+/g, ' ').trim()
  return s.length > 120 ? `${s.slice(0, 120)}…` : s
}

async function load(target = page.value) {
  loading.value = true
  error.value = ''
  try {
    const res = await studentApi.square({
      page: target,
      size,
      tagId: filters.value.tagId,
      status: filters.value.status || undefined,
      sort: filters.value.sort,
    })
    rows.value = res.records
    total.value = res.total
    pages.value = res.pages
    page.value = res.page || target
  } catch (e) {
    if (handleStudentForbidden(e, router)) return
    error.value = errorMessage(e, '广场加载失败')
  } finally {
    loading.value = false
  }
}

async function urge(item: FeedbackSquareItem) {
  if (!canUrge(item)) return
  actionError.value = ''
  urgingId.value = item.id
  try {
    const res = await studentApi.urge(item.id)
    item.urgeCount = res.urgeCount
    item.urgedByMe = res.urged
  } catch (e) {
    if (handleStudentForbidden(e, router)) return
    actionError.value = errorMessage(e, '代催失败')
  } finally {
    urgingId.value = null
  }
}

watch(
  () => [filters.value.tagId, filters.value.status, filters.value.sort],
  () => {
    page.value = 1
    void load(1)
  },
)

onMounted(() => {
  void loadTags()
  void load(1)
})
</script>

<template>
  <div class="enter">
    <h1 class="display">意见广场</h1>
    <p class="lede">看看大家都在关心什么。已绑定学号/姓名/手机的同学可以为他人意见代催或评论。</p>

    <InlineNotice v-if="missingNotice" tone="warn" class="square__missing">
      该意见不存在或已不可查看，已返回广场。
    </InlineNotice>

    <div class="square__bar">
      <div class="square__sorts" role="group" aria-label="排序方式">
        <button
          class="chip"
          :class="{ 'chip--on': filters.sort === 'hot' }"
          type="button"
          :aria-pressed="filters.sort === 'hot'"
          @click="filters.sort = 'hot'"
        >
          最热
        </button>
        <button
          class="chip"
          :class="{ 'chip--on': filters.sort === 'latest' }"
          type="button"
          :aria-pressed="filters.sort === 'latest'"
          @click="filters.sort = 'latest'"
        >
          最新
        </button>
      </div>
      <div class="square__selects">
        <select v-model="filters.tagId" class="input square__select" aria-label="按分类筛选">
          <option :value="null">全部分类</option>
          <option v-for="o in tags" :key="o.id" :value="o.id">{{ o.name }}</option>
        </select>
        <select v-model="filters.status" class="input square__select" aria-label="按状态筛选">
          <option value="">全部状态</option>
          <option v-for="o in SQUARE_STATUS_OPTIONS" :key="o.value" :value="o.value">
            {{ o.label }}
          </option>
        </select>
      </div>
    </div>

    <InlineNotice v-if="actionError" tone="error">{{ actionError }}</InlineNotice>

    <p v-if="loading && rows.length === 0" class="faint square__hint">正在加载广场…</p>
    <InlineNotice v-else-if="error" tone="error">{{ error }}</InlineNotice>
    <EmptyState
      v-else-if="rows.length === 0"
      title="广场上还没有意见"
      hint="换个筛选条件试试，或者去提一条。"
    >
      <RouterLink to="/" class="btn btn-primary">去提一条</RouterLink>
    </EmptyState>

    <ul v-else class="square-list">
      <li v-for="item in rows" :key="item.id" class="sqcard">
        <RouterLink
          :to="{ name: 'student-square-detail', params: { id: item.id } }"
          class="sqcard__main"
        >
          <span class="sqcard__head">
            <span class="sqcard__title">{{ item.title }}</span>
            <StampBadge :status="item.status" size="sm" />
          </span>
          <span class="sqcard__excerpt">{{ excerpt(item.content) }}</span>
          <span class="sqcard__meta">
            <span>{{ tagName(item.tagId) }}</span>
            <span v-if="item.emotion">{{ emotionName(item.emotion) }}</span>
            <span>{{ fromNow(item.createdAt) }}</span>
          </span>
        </RouterLink>
        <div class="sqcard__foot">
          <span class="sqcard__counts">
            <b class="num">{{ item.urgeCount ?? 0 }}</b> 代催 ·
            <b class="num">{{ item.commentCount ?? 0 }}</b> 评论
          </span>
          <button v-if="item.mine" class="btn btn-sm" type="button" disabled>我的意见</button>
          <button v-else-if="item.urgedByMe" class="btn btn-sm" type="button" disabled>已代催</button>
          <button v-else-if="!canUrge(item)" class="btn btn-sm" type="button" disabled>不可代催</button>
          <button
            v-else
            class="btn btn-sm"
            type="button"
            :disabled="urgingId === item.id"
            @click="urge(item)"
          >
            {{ urgingId === item.id ? '代催中…' : '代催' }}
          </button>
        </div>
      </li>
    </ul>

    <div v-if="pages > 1" class="square__pager">
      <button class="btn btn-sm" type="button" :disabled="loading || page <= 1" @click="load(page - 1)">
        上一页
      </button>
      <span class="faint num">{{ page }} / {{ pages }} · 共 {{ total }} 条</span>
      <button
        class="btn btn-sm"
        type="button"
        :disabled="loading || page >= pages"
        @click="load(page + 1)"
      >
        下一页
      </button>
    </div>
  </div>
</template>

<style scoped>
.square__bar {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  margin-top: var(--sp-5);
}

.square__missing {
  margin-top: var(--sp-3);
}

.square__sorts {
  display: flex;
  gap: var(--sp-2);
}

.chip {
  min-height: 36px;
  padding: 0 var(--sp-3);
  border: 1px solid var(--rule-strong);
  border-radius: 999px;
  background: transparent;
  color: var(--ink-soft);
  font-size: var(--fs-sm);
}

.chip--on {
  background: var(--ink);
  border-color: var(--ink);
  color: var(--paper-raised);
}

.square__selects {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--sp-2);
}

.square__select {
  min-height: 38px;
  padding: 4px 8px;
  font-size: var(--fs-sm);
}

.square__hint {
  padding: var(--sp-5) 0;
}

.square-list {
  list-style: none;
  padding: 0;
  margin: var(--sp-4) 0 0;
  border-top: 1px solid var(--rule);
}

.sqcard {
  border-bottom: 1px solid var(--rule);
  padding: var(--sp-4) 0;
}

.sqcard__main {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  color: var(--ink);
  border-bottom: 0;
}

.sqcard__head {
  display: flex;
  align-items: flex-start;
  gap: var(--sp-2);
}

.sqcard__title {
  flex: 1;
  font-size: var(--fs-body);
  font-weight: 600;
  line-height: 1.45;
}

.sqcard__excerpt {
  font-size: var(--fs-sm);
  color: var(--ink-soft);
  line-height: 1.65;
}

.sqcard__meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--ink-faint);
}

.sqcard__foot {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-top: var(--sp-3);
}

.sqcard__counts {
  font-size: var(--fs-xs);
  color: var(--ink-faint);
}

.sqcard__foot .btn {
  margin-left: auto;
  min-height: 32px;
  padding: 0 var(--sp-3);
  font-size: var(--fs-sm);
}

.square__pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: var(--sp-3);
  padding: var(--sp-4) 0;
}

@media (min-width: 1024px) {
  .square-list {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    column-gap: var(--sp-5);
  }
}

@media (max-width: 480px) {
  .sqcard__foot {
    flex-wrap: wrap;
  }

  .sqcard__foot .btn {
    margin-left: 0;
  }

  .square__pager {
    flex-wrap: wrap;
    gap: var(--sp-2);
  }
}

@media (max-width: 360px) {
  .square__selects {
    grid-template-columns: 1fr;
  }
}
</style>
