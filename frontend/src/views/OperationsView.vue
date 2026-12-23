<template>
  <div v-if="!projectId">
    <el-empty description="请先在顶部选择或创建一个项目" />
  </div>
  <div v-else class="page-stack">
    <el-card shadow="never">
      <template #header>
        <div class="toolbar">
          <span>报警中心</span>
          <el-button size="small" @click="loadAll">刷新</el-button>
        </div>
      </template>
      <el-table :data="alarms" size="small" max-height="260" empty-text="暂无报警记录">
        <el-table-column prop="severity" label="级别" width="95" />
        <el-table-column prop="category" label="分类" width="120" />
        <el-table-column prop="message" label="报警描述" show-overflow-tooltip />
        <el-table-column prop="durationSeconds" label="持续(秒)" width="90" />
        <el-table-column prop="status" label="状态" width="100" />
        <el-table-column label="操作" width="80">
          <template #default="{ row }">
            <el-button v-if="row.status === 'ACTIVE'" size="small" link type="primary" @click="ack(row.id)">确认</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-row :gutter="16">
      <el-col :span="14">
        <el-card shadow="never">
          <template #header><span>维保寿命追踪</span></template>
          <el-table :data="maintenance" size="small" empty-text="暂无维保配置项">
            <el-table-column prop="itemName" label="部件名称" />
            <el-table-column label="消耗进度" width="220">
              <template #default="{ row }">
                <el-progress
                  :percentage="Math.min(100, Math.round(row.consumedPct * 100))"
                  :status="row.healthStatus === 'ALARM' ? 'exception' : row.healthStatus === 'WARNING' ? 'warning' : 'success'"
                />
              </template>
            </el-table-column>
            <el-table-column label="已用/上限" width="140">
              <template #default="{ row }">
                {{ typeof row.consumedValue === 'number' ? row.consumedValue.toFixed(1) : '0.0' }} / {{ row.standardLimit }} {{ row.unit }}
              </template>
            </el-table-column>
            <el-table-column label="操作" width="80">
              <template #default="{ row }">
                <el-button size="small" link type="primary" @click="resetMaint(row.id)">复位</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>

      <el-col :span="10">
        <el-card shadow="never">
          <template #header><span>通用累计器 (Counter)</span></template>
          <el-table :data="counters" size="small" empty-text="暂无累计器">
            <el-table-column prop="counter_name" label="名称" />
            <el-table-column prop="counter_type" label="类型" width="130" />
            <el-table-column prop="accumulated_value" label="累计值" width="100" />
          </el-table>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { platformApi } from '../api/platform';

const props = defineProps<{ projectId: string }>();
const alarms = ref<any[]>([]);
const maintenance = ref<any[]>([]);
const counters = ref<any[]>([]);

let loadSeq = 0;

async function loadAll() {
  if (!props.projectId) return;
  const seq = ++loadSeq;
  try {
    const [aList, mList, cList] = await Promise.all([
      platformApi.listAlarms(props.projectId),
      platformApi.listMaintenance(props.projectId),
      platformApi.listCounters(props.projectId)
    ]);
    if (seq !== loadSeq) return;
    alarms.value = aList;
    maintenance.value = mList;
    counters.value = cList;
  } catch (e: any) {
    if (seq === loadSeq) {
      ElMessage.error(e?.message || '加载报警与维保数据失败');
    }
  }
}

async function ack(id: string) {
  try {
    await platformApi.ackAlarm(id);
    ElMessage.success('已确认');
    await loadAll();
  } catch (e: any) {
    ElMessage.error(e?.message || '确认失败');
  }
}

async function resetMaint(itemId: string) {
  try {
    await platformApi.resetMaintenance(props.projectId, itemId, '控制台人工维保复位');
    ElMessage.success('已复位并记录维保台账');
    await loadAll();
  } catch (e: any) {
    ElMessage.error(e?.message || '维保复位失败');
  }
}

watch(() => props.projectId, loadAll, { immediate: true });
</script>

<style scoped>
.page-stack { display: flex; flex-direction: column; gap: 16px; }
.toolbar { display: flex; justify-content: space-between; align-items: center; }
</style>
