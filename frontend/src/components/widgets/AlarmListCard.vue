<template>
  <el-card shadow="hover" class="widget-card">
    <template #header>
      <div class="card-header">
        <span>{{ propsConfig.title || '报警列表' }}</span>
        <el-button size="small" text @click="fetchAlarms">刷新</el-button>
      </div>
    </template>
    <el-table :data="alarms" size="small" max-height="220" empty-text="暂无报警记录">
      <el-table-column prop="severity" label="级别" width="85">
        <template #default="{ row }">
          <el-tag size="small" :type="row.severity === 'CRITICAL' ? 'danger' : 'warning'">
            {{ row.severity }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="message" label="描述" show-overflow-tooltip />
      <el-table-column prop="status" label="状态" width="95" />
      <el-table-column label="操作" width="70">
        <template #default="{ row }">
          <el-button v-if="row.status === 'ACTIVE'" size="small" link type="primary" @click="ack(row.id)">确认</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import type { AlarmEventItem } from '../../types/runtime';

const props = defineProps<{
  projectId: string;
  propsConfig: Record<string, any>;
}>();

const alarms = ref<AlarmEventItem[]>([]);

async function fetchAlarms() {
  if (!props.projectId) {
    alarms.value = [];
    return;
  }
  try {
    const resp = await fetch(`/api/v1/alarms/events?projectId=${props.projectId}&limit=50`);
    if (resp.ok) alarms.value = await resp.json();
  } catch {
    // ignore offline preview
  }
}

async function ack(id: string) {
  try {
    const resp = await fetch(`/api/v1/alarms/events/${id}/ack`, { method: 'POST' });
    if (!resp.ok) {
      throw new Error(`HTTP ${resp.status}`);
    }
    await fetchAlarms();
  } catch (e: any) {
    ElMessage.error(e?.message || '确认告警失败');
  }
}

watch(() => props.projectId, fetchAlarms);
onMounted(fetchAlarms);
</script>

<style scoped>
.widget-card { height: 100%; }
.card-header { display: flex; justify-content: space-between; align-items: center; font-weight: 600; }
</style>
