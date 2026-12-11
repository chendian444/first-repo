<script setup lang="ts">
import { computed } from 'vue'
import PanelTitle from '@/components/PanelTitle.vue'
import { fieldsFor, fieldHex, fieldValue, rawCommandValue, type WheelFrame } from '@/utils/wheel-telemetry'
const props = defineProps<{ frame?: WheelFrame | null; packetSequence?: number; schema?: string }>()
const fields = computed(() => fieldsFor(props.frame, props.schema))
const commandCodes = computed(() => fields.value.some(f => f.key === 'cmd1'))
</script>
<template>
  <section class="panel telemetry-table-panel">
    <PanelTitle title="固定遥测包" :right-text="packetSequence === undefined ? '等待数据' : `包序号 ${packetSequence}`" tone="blue" />
    <table class="telemetry-table" data-testid="telemetry-table">
      <thead><tr><th>编号</th><th>遥测参数</th><th>实时值</th><th>单位</th><th v-if="commandCodes">上报原码</th><th>数值编码</th></tr></thead>
      <tbody><tr v-for="(field, i) in fields" :key="field.key" :data-field="field.key">
        <td>TM{{ String(i + 1).padStart(3, '0') }}</td><td>{{ field.name }}</td>
        <td>{{ fieldValue(frame, field.key) }}</td><td>{{ field.unit || '—' }}</td><td v-if="commandCodes" class="command-raw">{{ rawCommandValue(frame, field.key) }}</td><td>{{ fieldHex(frame, field.key) }}</td>
      </tr></tbody>
    </table>
  </section>
</template>
