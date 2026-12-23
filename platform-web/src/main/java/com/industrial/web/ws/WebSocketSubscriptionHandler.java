package com.industrial.web.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.pipeline.TagDataConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket 实时订阅处理器：按项目/Tag 过滤订阅并支持连接清理。
 */
@Component
public class WebSocketSubscriptionHandler extends TextWebSocketHandler implements TagDataConsumer {
    private static final Logger log = LoggerFactory.getLogger(WebSocketSubscriptionHandler.class);
    private static final int MAX_TAGS_PER_SESSION = 2000;

    private final ObjectMapper objectMapper;
    private final Map<String, SessionSubscription> subscriptions = new ConcurrentHashMap<>();

    public WebSocketSubscriptionHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String consumerName() {
        return "websocket-push";
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        subscriptions.put(session.getId(), new SessionSubscription(session));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        subscriptions.remove(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        subscriptions.remove(session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        try {
            JsonNode root = objectMapper.readTree(message.getPayload());
            String type = root.path("type").asText("");
            if ("PING".equalsIgnoreCase(type)) {
                synchronized (session) {
                    if (session.isOpen()) {
                        session.sendMessage(new TextMessage("{\"type\":\"PONG\"}"));
                    }
                }
                return;
            }
            if ("SUBSCRIBE".equalsIgnoreCase(type)) {
                SessionSubscription sub = subscriptions.get(session.getId());
                if (sub == null) {
                    return;
                }
                String reqId = root.path("requestId").asText("");
                String projId = root.path("projectId").asText("").trim();
                if (projId.isEmpty()) {
                    return;
                }
                Set<String> ids = new HashSet<>();
                for (JsonNode n : root.path("tagIds")) {
                    if (ids.size() >= MAX_TAGS_PER_SESSION) {
                        break;
                    }
                    String tid = n.asText("").trim();
                    if (!tid.isEmpty()) {
                        ids.add(tid);
                    }
                }
                sub.snapshot = new SubscriptionSnapshot(reqId, projId, Set.copyOf(ids));
            }
        } catch (Exception e) {
            log.debug("Invalid WebSocket message from session={}: {}", session.getId(), e.getMessage());
        }
    }

    @Override
    public void onTagData(TagDataBatch batch) {
        if (subscriptions.isEmpty()) {
            return;
        }
        for (SessionSubscription sub : subscriptions.values()) {
            if (!sub.session.isOpen()) {
                subscriptions.remove(sub.session.getId());
                continue;
            }
            SubscriptionSnapshot snap = sub.snapshot;
            if (snap.tagIds().isEmpty() || snap.projectId().isEmpty() || !snap.projectId().equals(batch.projectId())) {
                continue;
            }
            List<Map<String, Object>> matched = new ArrayList<>();
            for (TagValue tv : batch.values()) {
                if (snap.tagIds().contains(tv.tagId())) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("tagId", tv.tagId());
                    item.put("value", tv.engineeringValue());
                    item.put("quality", tv.quality() == null ? "UNCERTAIN" : tv.quality().name());
                    item.put("receivedTimestamp", tv.receivedTimestamp() == null ? null : tv.receivedTimestamp().toString());
                    matched.add(item);
                }
            }
            if (!matched.isEmpty()) {
                push(sub, snap.requestId(), matched);
            }
        }
    }

    private void push(SessionSubscription sub, String requestId, List<Map<String, Object>> values) {
        try {
            Map<String, Object> payload = Map.of(
                "type", "TAG_DATA",
                "requestId", requestId,
                "timestamp", Instant.now().toString(),
                "values", values
            );
            String json = objectMapper.writeValueAsString(payload);
            synchronized (sub.session) {
                if (sub.session.isOpen()) {
                    sub.session.sendMessage(new TextMessage(json));
                }
            }
        } catch (Exception e) {
            log.debug("WebSocket push failed for session={}: {}", sub.session.getId(), e.getMessage());
        }
    }

    private record SubscriptionSnapshot(String requestId, String projectId, Set<String> tagIds) {
        static final SubscriptionSnapshot EMPTY = new SubscriptionSnapshot("", "", Set.of());
    }

    private static final class SessionSubscription {
        final WebSocketSession session;
        volatile SubscriptionSnapshot snapshot = SubscriptionSnapshot.EMPTY;

        SessionSubscription(WebSocketSession session) {
            this.session = session;
        }
    }
}
