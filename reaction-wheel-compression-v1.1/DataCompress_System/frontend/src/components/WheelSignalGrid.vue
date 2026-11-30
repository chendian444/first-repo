<script setup lang="ts">
import { computed } from 'vue'
import LineChart from '@/components/LineChart.vue'
import PanelTitle from '@/components/PanelTitle.vue'
import { signalFields, validFrame, frameLabels, type WheelFrame } from '@/utils/wheel-telemetry'
const props = defineProps<{ frames: WheelFrame[] }>()
const labels = computed(() => frameLabels(props.frames))
const plots = computed(() => signalFields.map((f, index) => ({ ...f, color: ['#1769ff', '#0daf9c', '#9a60e9', '#e59b26'][index % 4]!, data: props.frames.map(frame => validFrame(frame) ? Number(frame.status[f.key]) : NaN) })))
</script>
<template>
  <section class="signal-section">
    <div class="telemetry-section-title"><h2>遥测通道曲线</h2><b>16 通道</b></div>
    <div class="signal-grid" data-testid="signal-grid">
      <section v-for="plot in plots" :key="plot.key" class="panel signal-card" :data-channel="plot.key">
        <PanelTitle :title="plot.name" :right-text="plot.unit" tone="blue" />
        <LineChart :labels="labels" :series="[{ name: plot.name, data: plot.data, color: plot.color }]" y-min="dataMin" :height="205" />
      </section>
    </div>
  </section>
</template>
