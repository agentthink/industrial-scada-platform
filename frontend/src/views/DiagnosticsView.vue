<template>
  <div class="diag-stack">
    <el-card shadow="never">
      <template #header>
        <div style="display: flex; justify-content: space-between; align-items: center">
          <span>数据管线消费链路监控 (Pipeline Diagnostics)</span>
          <el-button size="small" @click="refresh">刷新</el-button>
        </div>
      </template>
      <el-table :data="rows" size="small" empty-text="等待管线指标">
        <el-table-column prop="consumer" label="消费者名称" />
        <el-table-column prop="queueDepth" label="当前队列积压" width="140" />
        <el-table-column prop="processedBatches" label="累计处理批次" width="150" />
        <el-table-column prop="droppedBatches" label="溢出丢弃批次" width="140" />
      </el-table>
    </el-card>

    <el-card v-if="projectId" shadow="never">
      <template #header>
        <span>工程配置发布历史 (Config Releases)</span>
      </template>
      <el-table :data="versions" size="small" empty-text="暂无发布记录">
        <el-table-column prop="versionNo" label="版本号" width="90" />
        <el-table-column prop="changeSummary" label="发布说明" />
        <el-table-column prop="checksum" label="校验和" width="180" show-overflow-tooltip />
        <el-table-column prop="createdAt" label="发布时间" width="210" />
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue';
import { platformApi } from '../api/platform';

const props = defineProps<{ projectId?: string }>();
const rows = ref<any[]>([]);
const versions = ref<any[]>([]);

let loadSeq = 0;

async function refresh() {
  const seq = ++loadSeq;
  try {
    const data = await platformApi.pipelineMetrics();
    if (seq !== loadSeq) return;
    rows.value = Object.entries(data).map(([consumer, m]: [string, any]) => ({
      consumer,
      queueDepth: m.queueDepth,
      processedBatches: m.processedBatches,
      droppedBatches: m.droppedBatches
    }));
    if (props.projectId) {
      const vList = await platformApi.listVersions(props.projectId);
      if (seq === loadSeq) {
        versions.value = vList;
      }
    } else {
      versions.value = [];
    }
  } catch {
    // ignore load error
  }
}

watch(() => props.projectId, refresh);
onMounted(refresh);
</script>

<style scoped>
.diag-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
</style>
