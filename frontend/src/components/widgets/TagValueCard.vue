<template>
  <el-card shadow="hover" class="widget-card">
    <template #header>
      <div class="card-header">
        <span>{{ propsConfig.title || '数值指标' }}</span>
        <el-tag v-if="propsConfig.showQuality !== false" size="small" :type="qualityTagType">
          {{ live?.quality || 'STALE' }}
        </el-tag>
      </div>
    </template>
    <div class="value-body">
      <span class="value-num">{{ formattedValue }}</span>
      <span v-if="propsConfig.unit" class="value-unit">{{ propsConfig.unit }}</span>
    </div>
    <div class="value-ts">{{ live?.receivedTimestamp || '--' }}</div>
  </el-card>
</template>

<script setup lang="ts">
import { computed } from 'vue';
import type { TagLiveValue } from '../../types/runtime';

const props = defineProps<{
  propsConfig: Record<string, any>;
  live?: TagLiveValue;
}>();

const formattedValue = computed(() => {
  const val = props.live?.value;
  if (val === undefined || val === null) return '--';
  if (typeof val === 'number' && typeof props.propsConfig.precision === 'number') {
    return val.toFixed(props.propsConfig.precision);
  }
  return String(val);
});

const qualityTagType = computed(() => {
  const q = props.live?.quality;
  if (q === 'GOOD') return 'success';
  if (q === 'COMM_LOST' || q === 'BAD') return 'danger';
  return 'warning';
});
</script>

<style scoped>
.widget-card { height: 100%; }
.card-header { display: flex; justify-content: space-between; align-items: center; font-weight: 600; }
.value-body { display: flex; align-items: baseline; gap: 6px; margin: 8px 0; }
.value-num { font-size: 28px; font-weight: 700; color: #303133; }
.value-unit { font-size: 14px; color: #909399; }
.value-ts { font-size: 12px; color: #909399; }
</style>
