<script setup lang="ts">
import { computed } from 'vue'
import LineChart from '@/components/LineChart.vue'
import PanelTitle from '@/components/PanelTitle.vue'
import { fieldsFor, signalValue, frameLabels, type WheelFrame } from '@/utils/wheel-telemetry'
const props = defineProps<{ frames: WheelFrame[]; schema?: string }>()
const legacyGroups = [
  { key: 'gyro', name: '三轴角速度', unit: '°/s', fields: ['gx', 'gy', 'gz'], labels: ['X', 'Y', 'Z'] },
  { key: 'angle', name: '融合倾角', unit: '°', fields: ['ax', 'ay'], labels: ['X', 'Y'] },
  { key: 'speed', name: '三轮转速', unit: 'rpm', fields: ['m1', 'm2', 'm3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'current', name: '转矩电流', unit: 'A', fields: ['iq1', 'iq2', 'iq3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'pid', name: 'PID 输出', unit: '', fields: ['pid1', 'pid2', 'pid3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'remote', name: '遥控反馈', unit: '', fields: ['rcx', 'rcy'], labels: ['X', 'Y'] }
]
const nativeGroups = [
  { key: 'gyro', name: '三轴角速度', unit: '°/s', fields: ['gx', 'gy', 'gz'], labels: ['X', 'Y', 'Z'] },
  { key: 'raw-angle', name: '融合估计航迹角', unit: '°', fields: ['angx', 'angy'], labels: ['航迹偏角', '航迹倾角'] },
  { key: 'speed', name: '三轮转速', unit: 'rpm', fields: ['spdx', 'spdy', 'spdz'], labels: ['M1', 'M2', 'M3'] },
  { key: 'current', name: '转矩电流', unit: 'A', fields: ['iq1', 'iq2', 'iq3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'vq', name: 'Vq 归一化指令', unit: '归一化', fields: ['vq1', 'vq2', 'vq3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'trim', name: '内部偏置', unit: '', fields: ['trim'], labels: ['trim'] },
  { key: 'battery', name: '电池输入电压', unit: 'V', fields: ['vbat'], labels: ['vbat'] }
]
const finalGroups = [
  { key: 'gyro', name: '三轴角速度', unit: '°/s', fields: ['gx', 'gy', 'gz'], labels: ['X', 'Y', 'Z'] },
  { key: 'speed', name: '三轮转速', unit: 'rpm', fields: ['rpm1', 'rpm2', 'rpm3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'current', name: '转矩电流', unit: 'A', fields: ['iq1', 'iq2', 'iq3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'vq', name: 'Vq 归一化指令', unit: '归一化', fields: ['vq1', 'vq2', 'vq3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'command', name: '期望姿态角', unit: '°', fields: ['cmd1', 'cmd2', 'cmd3'], labels: ['X', 'Y', 'Z'] },
  { key: 'battery', name: '电池输入电压', unit: 'V', fields: ['vbat'], labels: ['vbat'] }
]
const groups = computed(() => {
  const fields = fieldsFor(props.frames[props.frames.length - 1], props.schema)
  return fields.some(f => f.key === 'cmd1') ? finalGroups : fields.some(f => f.key === 'vbat') ? nativeGroups : legacyGroups
})
const labels = computed(() => frameLabels(props.frames))
const plots = computed(() => groups.value.map(group => ({ ...group, series: group.fields.map((key, i) => ({ name: group.labels[i]!, color: ['#1769ff', '#0daf9c', '#e69b28'][i]!, data: props.frames.map(f => signalValue(f, key)) })) })))
</script>
<template>
  <section class="signal-section">
    <div class="telemetry-section-title"><h2>遥测通道曲线</h2><b>{{ groups.length }} 组</b></div>
    <div class="signal-grid grouped-signals" data-testid="signal-grid">
      <section v-for="plot in plots" :key="plot.key" class="panel signal-card" :data-group="plot.key" :data-series="plot.fields.join(',')">
        <PanelTitle :title="plot.name" :right-text="plot.unit" tone="blue" />
        <LineChart :labels="labels" :series="plot.series" y-min="dataMin" :height="245" />
      </section>
    </div>
  </section>
</template>
