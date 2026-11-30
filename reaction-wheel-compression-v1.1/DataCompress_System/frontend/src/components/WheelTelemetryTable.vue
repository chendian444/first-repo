<script setup lang="ts">
import PanelTitle from '@/components/PanelTitle.vue'
import { wheelFields, fieldHex, fieldValue, type WheelFrame } from '@/utils/wheel-telemetry'
defineProps<{ frame?: WheelFrame | null; packetSequence?: number }>()
</script>
<template>
  <section class="panel telemetry-table-panel">
    <PanelTitle title="固定遥测包" :right-text="packetSequence === undefined ? '等待数据' : `包序号 ${packetSequence}`" tone="blue" />
    <table class="telemetry-table" data-testid="telemetry-table">
      <thead><tr><th>编号</th><th>遥测参数</th><th>实时值</th><th>单位</th><th>原码</th></tr></thead>
      <tbody><tr v-for="(field, i) in wheelFields" :key="field.key">
        <td>TM{{ String(i + 1).padStart(3, '0') }}</td><td>{{ field.name }}</td>
        <td>{{ fieldValue(frame, field.key) }}</td><td>{{ field.unit || '—' }}</td><td>{{ fieldHex(frame, field.key) }}</td>
      </tr></tbody>
    </table>
  </section>
</template>
