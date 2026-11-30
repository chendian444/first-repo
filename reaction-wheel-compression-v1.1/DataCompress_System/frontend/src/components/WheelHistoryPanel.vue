<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import PanelTitle from '@/components/PanelTitle.vue'
interface HistoryItem { runId: string; name?: string; download: string; updated: number; role: string }
const props = withDefaults(defineProps<{ roles?: ('sender' | 'receiver')[] }>(), { roles: () => ['sender'] })
const records = ref<HistoryItem[]>([]), page = ref(0)
const pageCount = computed(() => Math.max(1, Math.ceil(records.value.length / 5)))
const shown = computed(() => records.value.slice(page.value * 5, page.value * 5 + 5))
let timer: ReturnType<typeof setTimeout> | undefined, closed = false
async function refresh() {
  try {
    const groups = await Promise.all(props.roles.map(async role => {
      const r = await fetch(`/api/wheel/replay/recordings/${role}`, { signal: AbortSignal.timeout(5000) })
      if (!r.ok) throw Error('HTTP ' + r.status)
      return (await r.json()).map((item: HistoryItem) => ({ ...item, role }))
    }))
    if (!closed) { records.value = groups.flat().sort((a, b) => b.updated - a.updated); page.value = Math.min(page.value, pageCount.value - 1) }
  } catch { /* Retain the previous complete list during a temporary disconnect. */ }
  finally { if (!closed) timer = setTimeout(refresh, 5000) }
}
onMounted(refresh); onBeforeUnmount(() => { closed = true; if (timer) clearTimeout(timer) })
</script>
<template>
  <section class="panel wheel-history-panel">
    <PanelTitle title="历史离线结果" :right-text="`${records.length} 个记录`" tone="blue" />
    <div class="wheel-history-list">
      <a v-for="item in shown" :key="item.role + item.runId" :href="item.download" class="record-history-item"><span>{{ item.name || `${item.role === 'sender' ? 'TX' : 'RX'}_${item.runId.slice(0, 6)}` }}.zip</span><b>下载</b></a>
      <span v-if="!records.length" class="history-empty">暂无记录</span>
    </div>
    <div class="table-pagination"><button :disabled="page === 0" @click="page--">上一页</button><span>{{ page + 1 }} / {{ pageCount }}</span><button :disabled="page + 1 >= pageCount" @click="page++">下一页</button></div>
  </section>
</template>
