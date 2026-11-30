<script setup lang="ts">
withDefaults(defineProps<{ status?: string; wheel?: boolean }>(), { status: '接收服务在线', wheel: false })
</script>
<template>
  <div class="receiver-display-shell">
    <header class="topbar">
      <div class="brand"><span class="brand-cube"><i></i><i></i><i></i></span><span>数据压缩控制传输系统</span></div>
      <div class="top-actions"><span class="top-status"><b class="status-dot"></b>{{ status }}</span></div>
    </header>
    <aside class="receiver-display-sidebar">
      <div class="collapse-mark">☰</div>
      <nav><RouterLink to="/receiver" class="nav-item" :class="{ active: !wheel }"><span class="nav-icon">↙</span><span>接收监控</span></RouterLink><RouterLink to="/wheel-receiver" class="nav-item" :class="{ active: wheel }"><span class="nav-icon">◉</span><span>动量轮遥测</span></RouterLink></nav>
    </aside>
    <main class="receiver-display-area"><slot /></main>
  </div>
</template>
