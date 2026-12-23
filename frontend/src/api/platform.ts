async function request<T>(url: string, init?: RequestInit): Promise<T> {
  const baseHeaders: Record<string, string> =
    init?.body instanceof FormData ? {} : { 'Content-Type': 'application/json' };
  const mergedHeaders =
    init?.headers instanceof Headers
      ? Object.fromEntries(init.headers.entries())
      : (init?.headers as Record<string, string> | undefined);
  const resp = await fetch(url, {
    ...init,
    headers: { ...baseHeaders, ...mergedHeaders }
  });
  if (!resp.ok) {
    let msg = `HTTP ${resp.status}`;
    try {
      const err = await resp.json();
      msg = err.message || msg;
    } catch {
      // ignore
    }
    throw new Error(msg);
  }
  if (resp.status === 204) {
    return undefined as T;
  }
  const text = await resp.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export interface ProjectItem {
  id: string;
  projectCode: string;
  projectName: string;
  description?: string;
  status: string;
  configVersion: number;
}

export const platformApi = {
  listProjects: () => request<ProjectItem[]>('/api/v1/projects'),
  createProject: (body: { projectCode: string; projectName: string; description?: string }) =>
    request<{ id: string }>('/api/v1/projects', { method: 'POST', body: JSON.stringify(body) }),

  listAssets: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/assets`),
  listDevices: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/devices`),
  createDevice: (projectId: string, body: any) =>
    request<{ id: string }>(`/api/v1/projects/${projectId}/devices`, { method: 'POST', body: JSON.stringify(body) }),

  listDataSources: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/datasources`),
  createDataSource: (projectId: string, body: any) =>
    request<{ id: string }>(`/api/v1/projects/${projectId}/datasources`, { method: 'POST', body: JSON.stringify(body) }),

  listGroups: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/groups`),
  createGroup: (projectId: string, body: any) =>
    request<{ id: string }>(`/api/v1/projects/${projectId}/groups`, { method: 'POST', body: JSON.stringify(body) }),

  listTags: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/tags`),
  listBindings: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/bindings`),

  importTags: (projectId: string, file: File, dryRun: boolean) => {
    const fd = new FormData();
    fd.append('file', file);
    return request<{ dryRun: boolean; totalRows: number; importedCount: number; errors: string[] }>(
      `/api/v1/projects/${projectId}/tags/import?dryRun=${dryRun}`,
      { method: 'POST', body: fd }
    );
  },

  validateConfig: (projectId: string) =>
    request<{ valid: boolean; errors: string[] }>(`/api/v1/projects/${projectId}/config/validate`, { method: 'POST' }),
  publishConfig: (projectId: string, changeSummary: string) =>
    request<any>(`/api/v1/projects/${projectId}/config/publish`, {
      method: 'POST',
      body: JSON.stringify({ changeSummary })
    }),
  listVersions: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/config/versions`),
  rollbackVersion: (projectId: string, versionNo: number) =>
    request<any>(`/api/v1/projects/${projectId}/config/versions/${versionNo}/rollback`, { method: 'POST' }),

  listAlarms: (projectId: string) => request<any[]>(`/api/v1/alarms/events?projectId=${projectId}&limit=100`),
  ackAlarm: (eventId: string) => request<any>(`/api/v1/alarms/events/${eventId}/ack`, { method: 'POST' }),
  listCounters: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/counters`),
  listMaintenance: (projectId: string) => request<any[]>(`/api/v1/projects/${projectId}/maintenance/items`),
  resetMaintenance: (projectId: string, itemId: string, notes?: string) =>
    request<any>(`/api/v1/projects/${projectId}/maintenance/items/${itemId}/reset`, {
      method: 'POST',
      body: JSON.stringify({ actionType: 'RESET', notes })
    }),

  listViews: (projectId: string) => request<any[]>(`/api/v1/views?projectId=${projectId}`),
  pipelineMetrics: () => request<Record<string, any>>('/api/v1/diagnostics/pipeline'),

  aiStatus: () => request<AiStatusResponse>('/api/v1/ai/status'),
  aiChat: (payload: {
    projectId: string;
    question: string;
    history?: Array<{ role: string; content: string }>;
  }) =>
    request<AiChatResponse>('/api/v1/ai/chat', {
      method: 'POST',
      body: JSON.stringify(payload)
    })
};

export interface AiStatusResponse {
  enabled: boolean;
  configured: boolean;
  mode: 'LLM' | 'LOCAL_FALLBACK';
  engine: string;
  baseUrl: string;
  model: string;
}

export interface AiToolTrace {
  name: string;
  arguments: string;
  summary: string;
}

export interface AiReferencedTag {
  tagId: string;
  tagCode: string;
  tagName: string;
  assetPath?: string;
  unit?: string;
  value: unknown;
  quality: string;
  timestamp?: string;
}

export interface AiChartPoint {
  ts: string;
  value: number;
}

export interface AiChartSeries {
  tagId: string;
  tagCode: string;
  tagName: string;
  unit?: string;
  points: AiChartPoint[];
}

export interface AiChatResponse {
  reply: string;
  mode: 'LLM' | 'LOCAL_FALLBACK';
  model: string;
  latencyMs: number;
  toolCalls: AiToolTrace[];
  referencedTags: AiReferencedTag[];
  chartSeries: AiChartSeries[];
}
