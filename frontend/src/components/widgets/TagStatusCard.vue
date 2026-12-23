<template>
  <el-card shadow="hover" class="widget-card">
    <template #header>
      <div class="card-header">
        <span>{{ propsConfig.title || '状态指示' }}</span>
        <el-tag size="small" :type="live?.quality === 'GOOD' ? 'success' : 'warning'">
          {{ live?.quality || 'STALE' }}
        </el-tag>
      </div>
    </template>
    <div class="status-body">
      <span class="dot" :style="{ backgroundColor: dotColor }"></span>
      <span class="status-text">{{ statusText }}</span>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { computed } from 'vue';
import type { TagLiveValue } from '../../types/runtime';

const props = defineProps<{
  propsConfig: Record<string, any>;
  live?: TagLiveValue;
}>();

const isActive = computed(() => {
  const v = props.live?.value;
  return v === true || v === 1 || v === '1' || v === 'true';
});

const dotColor = computed(() => {
  if (!props.live || props.live.quality !== 'GOOD') return '#e6a23c';
  if (isActive.value) return props.propsConfig.onColor || '#67c23a';
  return props.propsConfig.offColor || '#909399';
});

const statusText = computed(() => {
  if (!props.live) return '未知';
  return isActive.value ? (props.propsConfig.onText || '运行 / ON') : (props.propsConfig.offText || '停止 / OFF');
});
</script>

<style scoped>
.widget-card { height: 100%; }
.card-header { display: flex; justify-content: space-between; align-items: center; font-weight: 600; }
.status-body { display: flex; align-items: center; gap: 12px; padding: 12px 0; }
.dot { width: 16px; height: 16px; border-radius: 50%; display: inline-block; }
.status-text { font-size: 16px; font-weight: 600; }
</style>
