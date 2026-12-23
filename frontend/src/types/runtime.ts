export type QualityCode =
  | 'GOOD'
  | 'UNCERTAIN'
  | 'BAD'
  | 'COMM_LOST'
  | 'TIMEOUT'
  | 'STALE'
  | 'DISABLED';

export interface TagLiveValue {
  tagId: string;
  value: unknown;
  quality: QualityCode;
  receivedTimestamp: string;
}

export type PresetComponentType =
  | 'tag-value'
  | 'tag-status'
  | 'trend'
  | 'alarm-list'
  | 'device-status';

export interface ViewComponentConfig {
  id: string;
  type: PresetComponentType;
  position: { x: number; y: number; w: number; h: number };
  props: Record<string, any>;
  bindings: Record<string, any>;
}

export interface ViewConfig {
  schemaVersion: '1.0';
  projectId: string;
  view: {
    viewId: string;
    name: string;
    route?: string;
    layout: {
      type: 'grid';
      columns: number;
      rowHeight?: number;
      gap?: number;
    };
    components: ViewComponentConfig[];
  };
}

export interface AlarmEventItem {
  id: string;
  category?: string;
  severity: string;
  message: string;
  status: string;
  occurredAt: string;
  durationSeconds?: number;
}
