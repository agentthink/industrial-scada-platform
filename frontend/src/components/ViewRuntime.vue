<template>
  <div class="runtime-grid" :style="gridStyle">
    <div
      v-for="comp in config.view.components"
      :key="comp.id"
      :style="itemStyle(comp)"
    >
      <TagValueCard
        v-if="comp.type === 'tag-value'"
        :props-config="comp.props"
        :live="tagValues[comp.bindings?.value?.tagId]"
      />
      <TagStatusCard
        v-else-if="comp.type === 'tag-status'"
        :props-config="comp.props"
        :live="tagValues[comp.bindings?.value?.tagId]"
      />
      <TrendChartCard
        v-else-if="comp.type === 'trend'"
        :props-config="comp.props"
        :series-bindings="comp.bindings?.series || []"
        :tag-values="tagValues"
      />
      <AlarmListCard
        v-else-if="comp.type === 'alarm-list'"
        :project-id="config.projectId"
        :props-config="comp.props"
      />
      <DeviceStatusCard
        v-else-if="comp.type === 'device-status'"
        :props-config="comp.props"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, watchEffect } from 'vue';
import type { ViewComponentConfig, ViewConfig } from '../types/runtime';
import { useTelemetryWs } from '../composables/useTelemetryWs';
import TagValueCard from './widgets/TagValueCard.vue';
import TagStatusCard from './widgets/TagStatusCard.vue';
import TrendChartCard from './widgets/TrendChartCard.vue';
import AlarmListCard from './widgets/AlarmListCard.vue';
import DeviceStatusCard from './widgets/DeviceStatusCard.vue';

const props = defineProps<{ config: ViewConfig }>();
const { tagValues, connect } = useTelemetryWs();

const boundTagIds = computed(() => {
  const ids = new Set<string>();
  for (const c of props.config.view.components) {
    const valTag = c.bindings?.value?.tagId;
    if (valTag) ids.add(valTag);
    for (const s of c.bindings?.series || []) {
      if (s.tagId) ids.add(s.tagId);
    }
  }
  return Array.from(ids);
});

watchEffect(() => {
  if (props.config.projectId && boundTagIds.value.length > 0) {
    connect(props.config.projectId, boundTagIds.value);
  }
});

const gridStyle = computed(() => ({
  display: 'grid',
  gridTemplateColumns: `repeat(${props.config.view.layout.columns || 12}, minmax(0, 1fr))`,
  gridAutoRows: `${props.config.view.layout.rowHeight || 64}px`,
  gap: `${props.config.view.layout.gap ?? 12}px`
}));

function itemStyle(comp: ViewComponentConfig) {
  return {
    gridColumn: `${comp.position.x + 1} / span ${comp.position.w}`,
    gridRow: `${comp.position.y + 1} / span ${comp.position.h}`
  };
}
</script>
