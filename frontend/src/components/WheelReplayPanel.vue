<script setup lang="ts">
import { computed, ref } from 'vue'
import PanelTitle from '@/components/PanelTitle.vue'
import WheelHistoryPanel from '@/components/WheelHistoryPanel.vue'
import WheelRecordPanel from '@/components/WheelRecordPanel.vue'
import WheelTelemetryTable from '@/components/WheelTelemetryTable.vue'
import WheelSignalGrid from '@/components/WheelSignalGrid.vue'
import { useWheelReplay } from '@/composables/useWheelReplay'
import { compressionRatio, phaseLabel } from '@/utils/wheel-telemetry'
const { state, settings, algorithms, active, algorithm, levels, error, busy, act, chooseAlgorithm, captureFiles, selectedCapture, uploadMessage, uploading, uploadCapture } = useWheelReplay()
const captureInput = ref<HTMLInputElement | null>(null)
async function chooseCapture(event: Event) {
  const input = event.target as HTMLInputElement, file = input.files?.[0]
  if (file) await uploadCapture(file)
  input.value = ''
}
const packet = computed(() => state.value?.lastPacket)
</script>
<template>
  <section class="wheel-dashboard replay-panel">
    <div class="telemetry-page-heading"><h1>动量轮遥测</h1><span class="telemetry-state" :class="{ online: state?.online }">{{ phaseLabel(state?.phase) }}</span></div>
    <div v-if="error" class="toast-message error" role="alert">{{ error }}</div>
    <div v-if="state?.phase === 'FAILED'" class="toast-message error" role="alert">传输失败：{{ state.error }}</div>
    <section class="panel wheel-config-panel">
      <PanelTitle title="数据源与压缩配置" />
      <form @submit.prevent="act('start')">
        <div v-if="settings.sourceMode === 'REPLAY'" class="wheel-capture-tools">
          <input ref="captureInput" class="capture-file-input" type="file" accept=".jsonl,.ndjson,.pcap,.pcapng" aria-label="上传抓包文件" :disabled="active || busy" @change="chooseCapture" />
          <button class="ui-button" type="button" :disabled="active || busy" @click="captureInput?.click()">{{ uploading ? '正在上传校验…' : '上传抓包' }}</button>
          <span v-if="selectedCapture" class="capture-summary" data-testid="capture-summary">{{ selectedCapture.format }} · {{ selectedCapture.frames }} 帧 · {{ ((settings.timing === 'CAPTURE_TIME' ? selectedCapture.durationMs : selectedCapture.fixed30DurationMs) / 1000).toFixed(2) }} s<span v-if="!selectedCapture.hasCaptureTime"> · 无抓包时间戳</span></span>
        </div>
        <div v-if="uploadMessage" class="capture-upload-success" role="status">{{ uploadMessage }}</div>
        <div class="wheel-config-grid">
          <label>数据源<select v-model="settings.sourceMode" :disabled="active" aria-label="数据源模式"><option value="REPLAY">抓包回放</option><option value="LIVE_UDP">在线采集 UDP</option></select></label>
          <template v-if="settings.sourceMode === 'REPLAY'">
            <label>抓包文件<select v-model="settings.capture" :disabled="active || busy" aria-label="抓包来源"><option disabled value="">请先上传抓包</option><option v-for="capture in captureFiles" :key="capture.id" :value="capture.id">{{ capture.name }}</option></select></label>
            <label>源时序<select v-model="settings.timing" :disabled="active" aria-label="源数据时序"><option value="FIXED30">30 Hz</option><option value="CAPTURE_TIME" :disabled="!selectedCapture?.hasCaptureTime">原始时序</option></select></label>
          </template>
          <template v-else>
            <label>监听 IPv4<input v-model="settings.listenHost" :disabled="active" aria-label="本机监听IPv4" /></label>
            <label>监听端口<input v-model.number="settings.listenPort" type="number" min="1024" max="65535" :disabled="active" aria-label="监听UDP端口" /></label>
          </template>
          <label>策略模式<select v-model="settings.strategyMode" aria-label="策略模式"><option value="MANUAL">手动控制</option><option value="AUTO">自动控制</option></select></label>
          <label>压缩算法<select v-model="settings.algorithm" :disabled="settings.strategyMode === 'AUTO'" @change="chooseAlgorithm" aria-label="压缩算法"><option v-for="item in algorithms" :key="item.name" :value="item.name">{{ item.name }}</option></select></label>
          <label>压缩等级<select v-model.number="settings.level" :disabled="settings.strategyMode === 'AUTO' || !algorithm?.supportsLevel" aria-label="压缩等级"><option v-for="level in levels" :key="level" :value="level">{{ level }}</option></select></label>
          <label>接收端 IPv4<input v-model="settings.udpHost" aria-label="目标IPv4" /></label>
          <label>接收端 UDP<input v-model.number="settings.udpPort" type="number" min="1024" max="65535" aria-label="UDP端口" /></label>
        </div>
        <div class="wheel-config-actions">
          <label v-if="settings.sourceMode === 'REPLAY'" class="inline-check"><input v-model="settings.loop" type="checkbox" :disabled="active" />循环回放</label>
          <div class="action-spacer"></div><button class="ui-button primary" type="submit" :disabled="active || busy || (settings.sourceMode === 'REPLAY' && !selectedCapture)">开始传输</button><button class="ui-button" type="button" :disabled="busy || (settings.sourceMode === 'REPLAY' && !selectedCapture)" @click="act('config')">应用配置</button><button class="ui-button danger" type="button" :disabled="!active || busy" @click="act('stop')">停止传输</button>
        </div>
      </form>
    </section>
    <div class="telemetry-kpis">
      <article><span>源采样帧</span><b>{{ state?.inputAccepted ?? 0 }}</b></article>
      <article><span>已确认窗口</span><b>{{ state?.packetsReceived ?? 0 }}<em> / {{ state?.packetsSent ?? 0 }}</em></b></article>
      <article><span>压缩算法</span><b>{{ packet?.algorithm ?? '—' }}</b></article>
      <article><span>压缩等级</span><b>{{ packet?.level ?? '—' }}</b></article>
      <article><span>压缩率</span><b>{{ compressionRatio(packet) }}</b></article>
      <article><span>恢复样本</span><b>{{ state?.decodedFrames ?? 0 }}</b></article>
    </div>
    <section class="panel wheel-session-panel wheel-session-inline"><dl><div><dt>当前任务</dt><dd>{{ state?.senderRecording?.name || '—' }}</dd></div><div><dt>接收目标</dt><dd>{{ state?.lastPacket?.destinationHost ? `${state.lastPacket.destinationHost}:${state.lastPacket.destinationPort}` : `${settings.udpHost}:${settings.udpPort}` }}</dd></div><div><dt>处理中窗口</dt><dd>{{ state?.inflightWindows ?? 0 }}</dd></div><div><dt>最近压缩</dt><dd>{{ (state?.compressMs ?? 0).toFixed(2) }} ms</dd></div></dl></section>
    <WheelTelemetryTable :frame="state?.latest" :packet-sequence="packet?.packetSeq" :schema="settings.sourceMode === 'LIVE_UDP' ? state?.latest?.statusSchema || 'cubli.status.final21' : selectedCapture?.statusSchema || 'cubli.status.final21'" />
    <WheelSignalGrid :frames="state?.history ?? []" :schema="settings.sourceMode === 'LIVE_UDP' ? state?.latest?.statusSchema || 'cubli.status.final21' : selectedCapture?.statusSchema || 'cubli.status.final21'" />
    <div class="wheel-record-grid">
      <WheelRecordPanel title="发送端离线输出与实时打印" role="sender" :recording="state?.senderRecording" />
      <WheelRecordPanel v-if="state?.config.externalEnabled === false" title="本机回环接收记录" role="receiver" :recording="state?.receiverRecording" />
    </div>
    <WheelHistoryPanel :roles="state?.config.externalEnabled === false ? ['sender', 'receiver'] : ['sender']" />
  </section>
</template>
