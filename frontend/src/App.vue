<template>
  <el-config-provider :locale="zhCn">
  <div class="app-shell">
    <!-- Dark Industrial Blue Topbar -->
    <header class="ind-topbar">
      <div class="topbar-left">
        <div class="brand-box">
          <span class="brand-badge">IDP</span>
          <span class="brand-title">通用工业数据平台</span>
        </div>

        <!-- Dual-mode Switcher: Runtime vs Gateway -->
        <div class="mode-switch">
          <button
            class="mode-btn"
            :class="{ active: workMode === 'runtime' }"
            @click="switchMode('runtime')"
          >
            运行工作台
          </button>
          <button
            class="mode-btn"
            :class="{ active: workMode === 'gateway' }"
            @click="switchMode('gateway')"
          >
            工程配置
          </button>
        </div>

        <!-- 4 Primary Tabs for Current Mode -->
        <nav class="topbar-tabs">
          <button
            v-for="tab in currentTabs"
            :key="tab.key"
            class="topbar-tab"
            :class="{ active: activeTab === tab.key }"
            @click="activeTab = tab.key"
          >
            {{ tab.label }}
          </button>
        </nav>
      </div>

      <div class="topbar-right">
        <div class="proj-picker">
          <span class="proj-label">工程</span>
          <el-select v-model="currentProjectId" size="small" placeholder="选择项目" style="width: 156px">
            <el-option v-for="p in projects" :key="p.id" :label="`${p.projectName} (V${p.configVersion})`" :value="p.id" />
          </el-select>
          <el-button size="small" class="ghost-btn" @click="showCreateProject = true">+ 新建</el-button>
        </div>

        <button class="ai-trigger-btn" @click="showAiDrawer = true" title="打开 AI 智能问数助手">
          ✦ AI 助手
        </button>

        <button class="theme-toggle" @click="toggleTheme" :title="isDark ? '切换浅色工控风' : '切换深空暗黑风'">
          {{ isDark ? '☀ 浅色工控' : '☾ 深空暗黑' }}
        </button>

        <div class="kernel-pill">
          <span class="kernel-dot"></span>
          <span>内核运行中</span>
        </div>
      </div>
    </header>

    <!-- Full-Width Workspace -->
    <main class="ind-main">
      <AssetMonitorView v-if="activeTab === 'runtime'" :project-id="currentProjectId" />
      <CanvasRuntimeView v-else-if="activeTab === 'canvas'" :project-id="currentProjectId" @open-designer="openDesigner" />
      <TrendsView v-else-if="activeTab === 'trends'" :project-id="currentProjectId" />
      <OperationsView v-else-if="activeTab === 'operations'" :project-id="currentProjectId" />
      <TagsView v-else-if="activeTab === 'tags'" :project-id="currentProjectId" />
      <DevicesView v-else-if="activeTab === 'devices'" :project-id="currentProjectId" />
      <CanvasDesignerView v-else-if="activeTab === 'designer'" :project-id="currentProjectId" />
      <DiagnosticsView v-else-if="activeTab === 'diagnostics'" :project-id="currentProjectId" />
    </main>

    <el-dialog v-model="showCreateProject" title="新建工程项目" width="400px">
      <el-form label-width="85px" size="small">
        <el-form-item label="项目编码"><el-input v-model="newProj.projectCode" placeholder="proj-001" /></el-form-item>
        <el-form-item label="项目名称"><el-input v-model="newProj.projectName" placeholder="演示产线" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showCreateProject = false">取消</el-button>
        <el-button type="primary" @click="createProject">创建</el-button>
      </template>
    </el-dialog>
    <AiAssistantDrawer v-model="showAiDrawer" :project-id="currentProjectId" :is-dark="isDark" />
  </div>
  </el-config-provider>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { ElMessage } from 'element-plus';
import zhCn from 'element-plus/es/locale/lang/zh-cn';
import { platformApi, type ProjectItem } from './api/platform';
import AssetMonitorView from './views/AssetMonitorView.vue';
import CanvasRuntimeView from './views/CanvasRuntimeView.vue';
import TrendsView from './views/TrendsView.vue';
import TagsView from './views/TagsView.vue';
import DevicesView from './views/DevicesView.vue';
import OperationsView from './views/OperationsView.vue';
import CanvasDesignerView from './views/CanvasDesignerView.vue';
import DiagnosticsView from './views/DiagnosticsView.vue';
import AiAssistantDrawer from './components/AiAssistantDrawer.vue';

const RUNTIME_TABS = [
  { key: 'runtime', label: '资产运行监控' },
  { key: 'canvas', label: '组态画面' },
  { key: 'trends', label: '实时与历史趋势' },
  { key: 'operations', label: '报警与维保' }
];

const GATEWAY_TABS = [
  { key: 'tags', label: '点表与资产模型' },
  { key: 'devices', label: '设备与数据源' },
  { key: 'designer', label: '组态设计器' },
  { key: 'diagnostics', label: '发布与管线诊断' }
];

const workMode = ref<'runtime' | 'gateway'>('runtime');
const activeTab = ref('runtime');
const isDark = ref(false);
const showAiDrawer = ref(false);

const currentTabs = computed(() => (workMode.value === 'runtime' ? RUNTIME_TABS : GATEWAY_TABS));

const projects = ref<ProjectItem[]>([]);
const currentProjectId = ref('');
const showCreateProject = ref(false);
const newProj = reactive({ projectCode: 'proj-001', projectName: '示例工程' });

function switchMode(mode: 'runtime' | 'gateway') {
  workMode.value = mode;
  activeTab.value = mode === 'runtime' ? 'runtime' : 'tags';
}

function openDesigner() {
  workMode.value = 'gateway';
  activeTab.value = 'designer';
}

function toggleTheme() {
  isDark.value = !isDark.value;
  document.documentElement.classList.toggle('theme-dark', isDark.value);
}

async function loadProjects() {
  try {
    projects.value = await platformApi.listProjects();
    if (projects.value.length > 0 && !currentProjectId.value) {
      currentProjectId.value = projects.value[0].id;
    }
  } catch {
    // ignore if backend offline
  }
}

async function createProject() {
  try {
    const res = await platformApi.createProject(newProj);
    showCreateProject.value = false;
    await loadProjects();
    currentProjectId.value = res.id;
    ElMessage.success('工程创建成功');
  } catch (e: any) {
    ElMessage.error(e.message);
  }
}

onMounted(loadProjects);
</script>

<style scoped>
.app-shell {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background: var(--ind-bg);
}

.ind-topbar {
  height: 56px;
  padding: 0 14px;
  background: var(--ind-topbar-bg);
  color: #f8fbff;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  box-shadow: 0 2px 10px rgba(8, 22, 42, 0.22);
  position: sticky;
  top: 0;
  z-index: 40;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  flex-shrink: 1;
}

.brand-box {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

.brand-badge {
  width: 30px;
  height: 30px;
  border-radius: 7px;
  background: linear-gradient(135deg, #38bdf8, #165dff);
  color: #fff;
  font-weight: 800;
  font-size: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  letter-spacing: 0.5px;
}

.brand-title {
  font-size: 15px;
  font-weight: 700;
  letter-spacing: 0.3px;
  white-space: nowrap;
}

.mode-switch {
  display: flex;
  background: rgba(255, 255, 255, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.16);
  border-radius: 8px;
  padding: 2px;
  flex-shrink: 0;
}

.mode-btn {
  border: none;
  background: transparent;
  color: rgba(255, 255, 255, 0.78);
  font-size: 12px;
  font-weight: 600;
  padding: 5px 11px;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.15s;
}

.mode-btn.active {
  background: #ffffff;
  color: #0e2c52;
}

.topbar-tabs {
  display: flex;
  align-items: center;
  gap: 2px;
  min-width: 0;
}

.topbar-tab {
  border: none;
  background: transparent;
  color: rgba(255, 255, 255, 0.8);
  font-size: 12.5px;
  font-weight: 500;
  padding: 6px 9px;
  border-radius: 6px;
  cursor: pointer;
  white-space: nowrap;
  transition: all 0.15s;
}

.topbar-tab:hover {
  background: rgba(255, 255, 255, 0.1);
  color: #ffffff;
}

.topbar-tab.active {
  background: rgba(56, 189, 248, 0.22);
  color: #ffffff;
  font-weight: 600;
  box-shadow: inset 0 -2px 0 #38bdf8;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-shrink: 0;
}

.proj-picker {
  display: flex;
  align-items: center;
  gap: 6px;
}

.proj-label {
  font-size: 12px;
  color: rgba(255, 255, 255, 0.72);
}

.ghost-btn {
  background: rgba(255, 255, 255, 0.12);
  border-color: rgba(255, 255, 255, 0.24);
  color: #ffffff;
}

.ghost-btn:hover {
  background: rgba(255, 255, 255, 0.22);
  color: #ffffff;
}

.ai-trigger-btn {
  border: 1px solid rgba(56, 189, 248, 0.5);
  background: rgba(56, 189, 248, 0.16);
  color: #bae6fd;
  font-size: 12px;
  font-weight: 600;
  padding: 5px 11px;
  border-radius: 6px;
  cursor: pointer;
  white-space: nowrap;
}

.ai-trigger-btn:hover {
  background: rgba(56, 189, 248, 0.28);
  color: #ffffff;
}

.theme-toggle {
  border: 1px solid rgba(255, 255, 255, 0.22);
  background: rgba(255, 255, 255, 0.1);
  color: #f0f6ff;
  font-size: 12px;
  padding: 5px 10px;
  border-radius: 6px;
  cursor: pointer;
  white-space: nowrap;
}

.theme-toggle:hover {
  background: rgba(255, 255, 255, 0.2);
}

.kernel-pill {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(16, 185, 129, 0.16);
  border: 1px solid rgba(16, 185, 129, 0.4);
  color: #a7f3d0;
  white-space: nowrap;
}

.kernel-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #10b981;
}

.ind-main {
  flex: 1;
  padding: 16px 18px;
}

@media (max-width: 1400px) {
  .proj-label {
    display: none;
  }
}

@media (max-width: 1240px) {
  .ind-topbar {
    height: auto;
    flex-wrap: wrap;
    padding: 10px 14px;
  }
}
</style>
