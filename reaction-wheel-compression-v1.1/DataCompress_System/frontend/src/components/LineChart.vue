<script setup lang="ts">
import * as echarts from 'echarts'
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
interface ChartSeries { name: string; data: number[]; color: string; dashed?: boolean; area?: boolean }
const props = withDefaults(defineProps<{
  labels: string[]; series: ChartSeries[]; yName?: string; yMax?: number
  yMin?: number | 'dataMin'; yInterval?: number; height?: number
  markerIndexes?: { index: number; label: string }[]
}>(), { yName: '', yMin: 0, height: 260, markerIndexes: () => [] })
const chartEl = ref<HTMLDivElement>()
let chart: echarts.ECharts | undefined, observer: ResizeObserver | undefined
function tick(value: number) {
  if (value && Math.abs(value) < .01) return value.toPrecision(2)
  return Number(value.toFixed(2)).toLocaleString('en-US', { maximumFractionDigits: 2 })
}
function render() {
  if (!chartEl.value) return
  chart ||= echarts.init(chartEl.value)
  const compact = chartEl.value.clientHeight < 260
  chart.setOption({
    animationDuration: 180,
    grid: { left: 14, right: 18, top: props.series.length > 1 || props.yName ? 38 : 20, bottom: 16, containLabel: true },
    tooltip: { trigger: 'axis', confine: true, backgroundColor: 'rgba(7,32,75,.94)', borderWidth: 0, textStyle: { color: '#fff', fontSize: 13 }, valueFormatter: (v: unknown) => typeof v === 'number' ? tick(v) : '—' },
    legend: props.series.length > 1 ? { top: 0, right: 8, textStyle: { color: '#536281', fontSize: 12 }, itemHeight: 3, itemWidth: 16 } : undefined,
    xAxis: { type: 'category', boundaryGap: false, data: props.labels, axisLine: { lineStyle: { color: '#dfe7f7' } }, axisTick: { show: false }, axisLabel: { color: '#6a7c99', fontSize: 12, margin: 10, hideOverlap: true } },
    yAxis: { type: 'value', min: props.yMin, max: props.yMax, interval: props.yInterval, splitNumber: compact ? 3 : 4, axisLabel: { color: '#6a7c99', fontSize: 12, margin: 10, hideOverlap: true, formatter: tick }, splitLine: { lineStyle: { color: '#e7eef8', type: 'dashed' } }, axisLine: { show: false }, axisTick: { show: false } },
    series: props.series.map((item, i) => ({
      name: item.name, type: 'line', smooth: false, data: item.data, connectNulls: false,
      showSymbol: item.data.length <= 20, symbol: 'circle', symbolSize: 4,
      lineStyle: { width: 2, color: item.color, type: item.dashed ? 'dashed' : 'solid' }, itemStyle: { color: item.color },
      areaStyle: item.area ? { color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [{ offset: 0, color: `${item.color}2b` }, { offset: 1, color: `${item.color}02` }]) } : undefined,
      markLine: i === 0 && props.markerIndexes.length ? { symbol: 'none', label: { fontSize: 12, color: '#1769ff' }, lineStyle: { color: '#8ab7ff', type: 'dashed' }, data: props.markerIndexes.map(m => ({ xAxis: props.labels[m.index], label: { formatter: m.label } })) } : undefined
    }))
  }, true)
}
onMounted(() => { render(); observer = new ResizeObserver(() => { chart?.resize(); render() }); if (chartEl.value) observer.observe(chartEl.value) })
watch(() => [props.labels, props.series, props.yMax, props.yMin, props.yInterval], render, { deep: true })
onBeforeUnmount(() => { observer?.disconnect(); chart?.dispose() })
</script>
<template>
  <div class="chart line-chart-shell" :style="{ height: `${height}px` }" role="img" :aria-label="series.map(s => s.name).join('、') + '曲线'" :data-points="labels.length">
    <span v-if="yName" class="chart-y-title">{{ yName }}</span><div ref="chartEl" class="line-chart-canvas"></div>
  </div>
</template>
