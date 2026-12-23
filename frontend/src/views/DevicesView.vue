<template>
  <div v-if="!projectId">
    <el-empty description="请先在顶部选择或创建一个项目" />
  </div>
  <div v-else class="page-stack">
    <el-card shadow="never">
      <div class="toolbar">
        <span class="section-title">配置发布与版本管理</span>
        <div class="btn-group">
          <el-button @click="onValidate">校验配置</el-button>
          <el-button type="primary" @click="onPublish">发布新版本 (热更新)</el-button>
          <el-button @click="loadAll">刷新</el-button>
        </div>
      </div>
      <el-table :data="versions" size="small" max-height="180" empty-text="暂无已发布版本">
        <el-table-column prop="versionNo" label="版本号" width="90" />
        <el-table-column prop="changeSummary" label="变更说明" />
        <el-table-column prop="checksum" label="校验和" width="180" show-overflow-tooltip />
        <el-table-column prop="createdAt" label="发布时间" width="190" />
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button size="small" link type="warning" @click="onRollback(row.versionNo)">回滚</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-row :gutter="16">
      <el-col :span="12">
        <el-card shadow="never">
          <template #header>
            <div class="toolbar">
              <span>设备与数据源 (DataSource)</span>
              <el-button size="small" type="primary" @click="showDsDialog = true">新增设备/数据源</el-button>
            </div>
          </template>
          <el-table :data="dataSources" size="small" empty-text="暂无数据源">
            <el-table-column prop="sourceCode" label="编码" width="120" />
            <el-table-column prop="sourceName" label="名称" />
            <el-table-column prop="protocolCode" label="协议" width="110" />
            <el-table-column prop="connectionConfigJson" label="连接参数" show-overflow-tooltip />
            <el-table-column prop="enabled" label="启用" width="65">
              <template #default="{ row }">
                <el-tag size="small" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '是' : '否' }}</el-tag>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>

      <el-col :span="12">
        <el-card shadow="never">
          <template #header>
            <div class="toolbar">
              <span>采集调度组 (CollectGroup)</span>
              <el-button size="small" type="primary" :disabled="dataSources.length === 0" @click="showGroupDialog = true">
                新增采集组
              </el-button>
            </div>
          </template>
          <el-table :data="groups" size="small" empty-text="暂无采集组">
            <el-table-column prop="groupCode" label="组编码" width="120" />
            <el-table-column prop="groupName" label="名称" />
            <el-table-column prop="scanIntervalMs" label="周期(ms)" width="90" />
            <el-table-column prop="maxBatchSize" label="单批上限" width="90" />
          </el-table>
        </el-card>
      </el-col>
    </el-row>

    <el-dialog v-model="showDsDialog" title="新增设备与 Modbus/S7 数据源" width="480px">
      <el-form label-width="100px" size="small">
        <el-form-item label="设备编码"><el-input v-model="dsForm.deviceCode" placeholder="dev-plc-01" /></el-form-item>
        <el-form-item label="数据源编码"><el-input v-model="dsForm.sourceCode" placeholder="ds-modbus-01" /></el-form-item>
        <el-form-item label="协议驱动">
          <el-select v-model="dsForm.driverId" style="width: 100%">
            <el-option label="Modbus TCP (块聚合)" value="modbus-tcp" />
            <el-option label="西门子 S7 (PLC4X)" value="siemens-s7" />
          </el-select>
        </el-form-item>
        <el-form-item label="PLC IP"><el-input v-model="dsForm.host" placeholder="127.0.0.1" /></el-form-item>
        <el-form-item label="端口/参数">
          <el-input-number v-model="dsForm.port" :min="1" :max="65535" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showDsDialog = false">取消</el-button>
        <el-button type="primary" @click="createDeviceAndDs">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="showGroupDialog" title="新增采集调度组" width="420px">
      <el-form label-width="100px" size="small">
        <el-form-item label="所属数据源">
          <el-select v-model="groupForm.dataSourceId" style="width: 100%">
            <el-option v-for="ds in dataSources" :key="ds.id" :label="ds.sourceCode" :value="ds.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="组编码"><el-input v-model="groupForm.groupCode" placeholder="analog-fast" /></el-form-item>
        <el-form-item label="采集周期(ms)"><el-input-number v-model="groupForm.scanIntervalMs" :min="50" :step="100" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showGroupDialog = false">取消</el-button>
        <el-button type="primary" @click="createGroup">创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { platformApi } from '../api/platform';

const props = defineProps<{ projectId: string }>();

const dataSources = ref<any[]>([]);
const groups = ref<any[]>([]);
const versions = ref<any[]>([]);
const showDsDialog = ref(false);
const showGroupDialog = ref(false);

const dsForm = reactive({ deviceCode: 'dev-plc-01', sourceCode: 'ds-modbus-01', driverId: 'modbus-tcp', host: '127.0.0.1', port: 5020 });
const groupForm = reactive({ dataSourceId: '', groupCode: 'analog-fast', scanIntervalMs: 500 });

let loadSeq = 0;

async function loadAll() {
  if (!props.projectId) return;
  const seq = ++loadSeq;
  try {
    const [dsList, gList, vList] = await Promise.all([
      platformApi.listDataSources(props.projectId),
      platformApi.listGroups(props.projectId),
      platformApi.listVersions(props.projectId)
    ]);
    if (seq !== loadSeq) return;
    dataSources.value = dsList;
    groups.value = gList;
    versions.value = vList;
    if (!dsList.some((d) => d.id === groupForm.dataSourceId)) {
      groupForm.dataSourceId = dsList.length > 0 ? dsList[0].id : '';
    }
  } catch (e: any) {
    if (seq === loadSeq) {
      ElMessage.error(e?.message || '加载设备与配置失败');
    }
  }
}

async function createDeviceAndDs() {
  try {
    const dev = await platformApi.createDevice(props.projectId, {
      deviceCode: dsForm.deviceCode,
      deviceName: dsForm.deviceCode,
      enabled: true
    });
    const isModbus = dsForm.driverId === 'modbus-tcp';
    await platformApi.createDataSource(props.projectId, {
      deviceId: dev.id,
      sourceCode: dsForm.sourceCode,
      sourceName: dsForm.sourceCode,
      protocolCode: isModbus ? 'MODBUS_TCP' : 'S7',
      driverId: dsForm.driverId,
      connectionConfigJson: JSON.stringify(
        isModbus
          ? { host: dsForm.host, port: dsForm.port, unitId: 1, maxGapWords: 5, maxPacketWords: 118 }
          : { host: dsForm.host, rack: 0, slot: 1 }
      ),
      connectTimeoutMs: 5000,
      readTimeoutMs: 3000,
      enabled: true
    });
    showDsDialog.value = false;
    ElMessage.success('设备与数据源已创建');
    await loadAll();
  } catch (e: any) {
    ElMessage.error(e.message);
  }
}

async function createGroup() {
  try {
    await platformApi.createGroup(props.projectId, {
      dataSourceId: groupForm.dataSourceId,
      groupCode: groupForm.groupCode,
      groupName: groupForm.groupCode,
      scanIntervalMs: groupForm.scanIntervalMs,
      readTimeoutMs: 3000,
      maxBatchSize: 500,
      enabled: true
    });
    showGroupDialog.value = false;
    ElMessage.success('采集组已创建');
    await loadAll();
  } catch (e: any) {
    ElMessage.error(e.message);
  }
}

async function onValidate() {
  try {
    const res = await platformApi.validateConfig(props.projectId);
    if (res.valid) ElMessage.success('配置校验通过');
    else ElMessage.error(res.errors.join('；'));
  } catch (e: any) {
    ElMessage.error(e?.message || '配置校验请求失败');
  }
}

async function onPublish() {
  try {
    const { value } = await ElMessageBox.prompt('请输入本次发布变更说明', '发布版本快照', { inputValue: '配置更新' });
    const ver = await platformApi.publishConfig(props.projectId, value);
    ElMessage.success(`已发布版本 V${ver.versionNo} 并触发局部热更新`);
    await loadAll();
  } catch (e: any) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(e?.message || '发布失败');
  }
}

async function onRollback(versionNo: number) {
  try {
    await platformApi.rollbackVersion(props.projectId, versionNo);
    ElMessage.success(`已回滚至 V${versionNo}`);
    await loadAll();
  } catch (e: any) {
    ElMessage.error(e?.message || '回滚失败');
  }
}

watch(() => props.projectId, loadAll, { immediate: true });
</script>

<style scoped>
.page-stack { display: flex; flex-direction: column; gap: 16px; }
.toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.section-title { font-weight: 600; font-size: 15px; }
.btn-group { display: flex; gap: 8px; }
</style>
