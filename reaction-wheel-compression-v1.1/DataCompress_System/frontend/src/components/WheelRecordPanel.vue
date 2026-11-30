<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import PanelTitle from '@/components/PanelTitle.vue'
import type { WheelRecording } from '@/utils/wheel-telemetry'
const props = defineProps<{ recording?: WheelRecording; title: string; role: 'sender' | 'receiver' }>()
interface PastRecording { runId: string; name?: string; csvBytes: number; download: string }
const past = ref<PastRecording[]>([]), page = ref(0)
const lines = computed(() => (props.recording?.events || []).slice(-10))
const history = computed(() => past.value.slice(page.value * 5, page.value * 5 + 5))
let timer: ReturnType<typeof setTimeout> | undefined, closed = false
async function load() {
  try {
    const response = await fetch(`/api/wheel/replay/recordings/${props.role}`, { signal: AbortSignal.timeout(5000) })
    if (response.ok && !closed) past.value = await response.json()
  } catch { /* Keep the previous list during a temporary disconnect. */ }
  finally { if (!closed) timer = setTimeout(load, 5000) }
}
function clock(time: string) { return new Date(time).toLocaleTimeString('zh-CN', { hour12: false, timeZone: 'Asia/Shanghai' }) }
onMounted(load); onBeforeUnmount(() => { closed = true; if (timer) clearTimeout(timer) })
</script>
<template>
  <section class="panel record-panel">
    <PanelTitle :title="title" />
    <div class="record-toolbar">
      <span>{{ role === 'sender' ? '源记录' : '接收记录' }} <b>{{ role === 'sender' ? recording?.sourceFrames ?? 0 : recording?.receivedFrames ?? 0 }}</b> 帧</span>
      <span>压缩窗口 <b>{{ recording?.packets ?? 0 }}</b></span>
      <a v-if="recording?.download" :href="recording.download" class="record-download">下载离线结果</a>
    </div>
    <div class="record-log" data-testid="recording-log" role="log">
      <div v-for="(line, i) in lines" :key="i" class="record-log-line">
        <time>{{ clock(line.time) }}</time><b>{{ line.type }}</b><span :title="line.message">{{ line.message }}</span>
      </div>
      <div v-if="!lines.length" class="log-empty">等待记录</div>
    </div>
    <div class="record-history">
      <div class="record-history-title"><h3>历史离线结果</h3><div v-if="past.length > 5"><button type="button" :disabled="page === 0" @click="page--">上一页</button><button type="button" :disabled="(page + 1) * 5 >= past.length" @click="page++">下一页</button></div></div>
      <a v-for="item in history" :key="item.runId" :href="item.download" class="record-history-item"><span>{{ item.name || `${role === 'sender' ? 'TX' : 'RX'}_${item.runId.slice(0, 6)}` }}.zip</span><b>下载</b></a>
      <div v-if="!past.length" class="history-empty">暂无记录</div>
    </div>
  </section>
</template>
