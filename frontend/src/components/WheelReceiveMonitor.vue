<script setup lang="ts">
import { computed } from 'vue'
import PanelTitle from '@/components/PanelTitle.vue'
import { compressionRatio, phaseLabel, type WheelState } from '@/utils/wheel-telemetry'
const props = defineProps<{ state: WheelState | null }>()
const recent = computed(() => (props.state?.packetHistory || []).slice(-8).reverse())
</script>
<template>
  <section class="wheel-dashboard receive-overview" data-testid="wheel-receive-monitor">
    <div class="telemetry-page-heading"><h1>遥测接收监控</h1><span class="telemetry-state" :class="{ online: state?.online }">{{ phaseLabel(state?.phase) }}</span></div>
    <div class="telemetry-kpis">
      <article><span>实际接收窗口</span><b data-testid="monitor-packets">{{ state?.packetsReceived ?? 0 }}</b></article>
      <article><span>恢复样本</span><b data-testid="monitor-frames">{{ state?.decodedFrames ?? 0 }}</b></article>
      <article><span>压缩算法</span><b>{{ state?.lastPacket?.algorithm || '—' }}</b></article>
      <article><span>压缩等级</span><b>{{ state?.lastPacket?.level ?? '—' }}</b></article>
      <article><span>压缩率</span><b>{{ compressionRatio(state?.lastPacket) }}</b></article>
      <article><span>监听 UDP</span><b>{{ state?.receivePort ?? 19031 }}</b></article>
    </div>
    <div class="receive-overview-grid">
      <section class="panel wheel-session-panel"><PanelTitle title="接收处理" /><dl>
        <div><dt>当前任务</dt><dd>{{ state?.receiverRecording?.name || '等待遥测 UDP' }}</dd></div>
        <div><dt>窗口原文</dt><dd>{{ ((state?.rawBytes || 0) / 1024).toFixed(2) }} KB</dd></div>
        <div><dt>压缩载荷</dt><dd>{{ ((state?.compressedBytes || 0) / 1024).toFixed(2) }} KB</dd></div>
        <div><dt>UDP 字节</dt><dd>{{ ((state?.udpBytes || 0) / 1024).toFixed(2) }} KB</dd></div>
        <div><dt>完整性</dt><dd>{{ state?.packetsReceived ? 'CRC / SHA-256 通过' : '未收到遥测 UDP' }}</dd></div>
        <div><dt>错误</dt><dd>{{ state?.errors ?? 0 }}</dd></div>
      </dl><nav><RouterLink to="/wheel-receiver">查看动量轮遥测</RouterLink><a v-if="state?.receiverRecording?.download" :href="state.receiverRecording.download">下载离线结果</a></nav></section>
      <section class="panel receive-packet-panel"><PanelTitle title="最近接收窗口" /><table class="receive-packet-table"><thead><tr><th>包序号</th><th>算法 / 等级</th><th>样本</th><th>压缩载荷</th></tr></thead><tbody><tr v-for="p in recent" :key="p.packetSeq"><td>{{ p.packetSeq }}</td><td>{{ p.algorithm }} / {{ p.level }}</td><td>{{ p.sampleCount }}</td><td>{{ p.compressedBytes }} B</td></tr><tr v-if="!recent.length"><td colspan="4">等待遥测 UDP</td></tr></tbody></table></section>
    </div>
  </section>
</template>
