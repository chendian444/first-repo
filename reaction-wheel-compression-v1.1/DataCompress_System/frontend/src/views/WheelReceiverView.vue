<script setup lang="ts">
import { computed } from 'vue'
import ReceiverShell from '@/layouts/ReceiverShell.vue'
import PanelTitle from '@/components/PanelTitle.vue'
import WheelRecordPanel from '@/components/WheelRecordPanel.vue'
import WheelTelemetryTable from '@/components/WheelTelemetryTable.vue'
import WheelSignalGrid from '@/components/WheelSignalGrid.vue'
import { useWheelReplay } from '@/composables/useWheelReplay'
import { compressionRatio, phaseLabel } from '@/utils/wheel-telemetry'
const { state, error } = useWheelReplay(true)
const packet = computed(() => state.value?.lastPacket)
</script>
<template>
  <ReceiverShell wheel :status="state?.online ? '遥测接收中' : '接收服务在线'">
    <section class="wheel-dashboard wheel-receiver-dashboard">
      <div class="telemetry-page-heading"><h1>动量轮接收端</h1><span class="telemetry-state" :class="{ online: state?.online }">{{ phaseLabel(state?.phase) }}</span></div>
      <div v-if="error || state?.error" class="toast-message error" role="alert">{{ error || state?.error }}</div>
      <div v-if="state && state.runtimeRole !== 'receiver'" class="toast-message error">请运行 start-receiver.bat 启动接收端</div>
      <div class="telemetry-kpis">
        <article><span>接收窗口</span><b>{{ state?.packetsReceived ?? 0 }}</b></article>
        <article><span>恢复样本</span><b>{{ state?.decodedFrames ?? 0 }}</b></article>
        <article><span>压缩算法</span><b>{{ packet?.algorithm ?? '—' }}</b></article>
        <article><span>压缩等级</span><b>{{ packet?.level ?? '—' }}</b></article>
        <article><span>压缩率</span><b>{{ compressionRatio(packet) }}</b></article>
        <article><span>UDP 端口</span><b>{{ state?.receivePort ?? 19031 }}</b></article>
      </div>
      <div class="telemetry-workspace">
        <WheelTelemetryTable :frame="state?.latest" :packet-sequence="packet?.packetSeq" />
        <div class="telemetry-side-stack">
          <section class="panel wheel-session-panel"><PanelTitle title="接收状态" /><dl><div><dt>当前任务</dt><dd>{{ state?.receiverRecording?.name || '—' }}</dd></div><div><dt>窗口样本</dt><dd>{{ packet?.sampleCount ?? 0 }}</dd></div><div><dt>原始窗口</dt><dd>{{ packet?.rawBytes ?? 0 }} B</dd></div><div><dt>压缩载荷</dt><dd>{{ packet?.compressedBytes ?? 0 }} B</dd></div><div><dt>完整性</dt><dd>{{ packet ? '校验通过' : '等待数据' }}</dd></div></dl></section>
          <WheelRecordPanel title="接收端离线输出与实时打印" role="receiver" :recording="state?.receiverRecording" />
        </div>
      </div>
      <WheelSignalGrid :frames="state?.history ?? []" />
    </section>
  </ReceiverShell>
</template>
