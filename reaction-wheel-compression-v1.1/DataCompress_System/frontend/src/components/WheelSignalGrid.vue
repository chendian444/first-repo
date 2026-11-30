<script setup lang="ts">
import { computed } from 'vue'
import LineChart from '@/components/LineChart.vue'
import PanelTitle from '@/components/PanelTitle.vue'
import { validFrame, frameLabels, type WheelFrame } from '@/utils/wheel-telemetry'
const props = defineProps<{ frames: WheelFrame[] }>()
const groups = [
  { key: 'gyro', name: '三轴角速度', unit: '°/s', fields: ['gx', 'gy', 'gz'], labels: ['X', 'Y', 'Z'] },
  { key: 'angle', name: '融合倾角', unit: '°', fields: ['ax', 'ay'], labels: ['X', 'Y'] },
  { key: 'speed', name: '三轮转速', unit: 'rpm', fields: ['m1', 'm2', 'm3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'current', name: '转矩电流', unit: 'A', fields: ['iq1', 'iq2', 'iq3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'pid', name: 'PID 输出', unit: '', fields: ['pid1', 'pid2', 'pid3'], labels: ['M1', 'M2', 'M3'] },
  { key: 'remote', name: '遥控反馈', unit: '', fields: ['rcx', 'rcy'], labels: ['X', 'Y'] }
]
const labels = computed(() => frameLabels(props.frames))
const plots = computed(() => groups.map(group => ({ ...group, series: group.fields.map((key, i) => ({ name: group.labels[i]!, color: ['#1769ff', '#0daf9c', '#e69b28'][i]!, data: props.frames.map(f => validFrame(f) ? Number(f.status[key]) : NaN) })) })))
</script>
<template>
  <section class="signal-section">
    <div class="telemetry-section-title"><h2>遥测通道曲线</h2><b>6 组</b></div>
    <div class="signal-grid grouped-signals" data-testid="signal-grid">
      <section v-for="plot in plots" :key="plot.key" class="panel signal-card" :data-group="plot.key" :data-series="plot.fields.join(',')">
        <PanelTitle :title="plot.name" :right-text="plot.unit" tone="blue" />
        <LineChart :labels="labels" :series="plot.series" y-min="dataMin" :height="245" />
      </section>
    </div>
  </section>
</template>
