<template>
  <el-card shadow="hover" class="widget-card">
    <template #header>
      <div class="card-header">
        <span>{{ propsConfig.title || '管线与连接状态' }}</span>
        <el-button size="small" text @click="refresh">刷新</el-button>
      </div>
    </template>
    <el-table :data="rows" size="small" max-height="220" empty-text="等待采集管线启动">
      <el-table-column prop="consumer" label="消费链路" />
      <el-table-column prop="queueDepth" label="队列积压" width="85" />
      <el-table-column prop="processedBatches" label="已处理批次" width="95" />
      <el-table-column prop="droppedBatches" label="丢弃" width="70" />
    </el-table>
  </el-card>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue';

defineProps<{ propsConfig: Record<string, any> }>();

interface MetricRow {
  consumer: string;
  queueDepth: number;
  processedBatches: number;
  droppedBatches: number;
}

const rows = ref<MetricRow[]>([]);

async function refresh() {
  try {
    const resp = await fetch('/api/v1/diagnostics/pipeline');
    if (resp.ok) {
      const data = await resp.json();
      rows.value = Object.entries(data).map(([consumer, m]: [string, any]) => ({
        consumer,
        queueDepth: m.queueDepth,
        processedBatches: m.processedBatches,
        droppedBatches: m.droppedBatches
      }));
    }
  } catch {
    // ignore offline preview
  }
}

onMounted(refresh);
</script>

<style scoped>
.widget-card { height: 100%; }
.card-header { display: flex; justify-content: space-between; align-items: center; font-weight: 600; }
</style>
