import { onBeforeUnmount, reactive, ref } from 'vue';
import type { TagLiveValue } from '../types/runtime';

export function useTelemetryWs() {
  const connected = ref(false);
  const tagValues = reactive<Record<string, TagLiveValue>>({});
  let ws: WebSocket | null = null;
  let pingTimer: number | null = null;
  let reconnectTimer: number | null = null;
  let currentProjectId = '';
  let currentTagIds: string[] = [];

  function connect(projectId: string, tagIds: string[]) {
    if (projectId !== currentProjectId) {
      for (const k of Object.keys(tagValues)) {
        delete tagValues[k];
      }
    }
    currentProjectId = projectId;
    currentTagIds = tagIds;
    cleanup();
    if (!projectId || tagIds.length === 0) {
      connected.value = false;
      return;
    }

    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const url = `${protocol}//${window.location.host}/ws/telemetry`;
    ws = new WebSocket(url);

    ws.onopen = () => {
      connected.value = true;
      sendSubscribe();
      pingTimer = window.setInterval(() => {
        if (ws?.readyState === WebSocket.OPEN) {
          ws.send(JSON.stringify({ type: 'PING' }));
        }
      }, 20_000);
    };

    ws.onmessage = (evt) => {
      try {
        const msg = JSON.parse(evt.data);
        if (msg.type === 'TAG_DATA' && Array.isArray(msg.values)) {
          for (const item of msg.values as TagLiveValue[]) {
            tagValues[item.tagId] = item;
          }
        }
      } catch {
        // ignore malformed frame
      }
    };

    ws.onclose = () => {
      connected.value = false;
      if (pingTimer !== null) {
        clearInterval(pingTimer);
        pingTimer = null;
      }
      if (currentTagIds.length > 0) {
        reconnectTimer = window.setTimeout(() => connect(currentProjectId, currentTagIds), 3000);
      }
    };
  }

  function sendSubscribe() {
    if (ws?.readyState === WebSocket.OPEN && currentTagIds.length > 0) {
      ws.send(
        JSON.stringify({
          type: 'SUBSCRIBE',
          requestId: `sub-${Date.now()}`,
          projectId: currentProjectId,
          tagIds: currentTagIds
        })
      );
    }
  }

  function cleanup() {
    if (pingTimer !== null) clearInterval(pingTimer);
    if (reconnectTimer !== null) clearTimeout(reconnectTimer);
    pingTimer = null;
    reconnectTimer = null;
    if (ws) {
      ws.onclose = null;
      ws.close();
      ws = null;
    }
  }

  onBeforeUnmount(cleanup);

  return { connected, tagValues, connect, disconnect: cleanup };
}
