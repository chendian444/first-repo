<script setup lang="ts">
import { computed } from 'vue'
import PanelTitle from '@/components/PanelTitle.vue'
import type { WheelRecording } from '@/utils/wheel-telemetry'
const props = defineProps<{ recording?: WheelRecording; title: string; role: 'sender' | 'receiver' }>()
const lines = computed(() => (props.recording?.events || []).slice(-10))
function clock(time: string) { return new Date(time).toLocaleTimeString('zh-CN', { hour12: false, timeZone: 'Asia/Shanghai' }) }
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

  </section>
</template>
