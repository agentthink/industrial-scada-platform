package com.industrial.mqtt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.mqtt.BoundedDiskBuffer.BufferedMessage;
import com.industrial.pipeline.TagDataConsumer;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/**
 * MQTT 出站发布消费者：严格按工业契约发布遥测 JSON，断网时写入有界本地磁盘队列并在重连后按原 messageId 幂等补发。
 */
@Component
public class MqttOutboundPublisher implements TagDataConsumer {
    private static final Logger log = LoggerFactory.getLogger(MqttOutboundPublisher.class);

    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final String brokerUrl;
    private final String tenantId;
    private final String clientId;
    private final BoundedDiskBuffer diskBuffer;
    private final Object publishLock = new Object();
    private volatile MqttClient client;

    public MqttOutboundPublisher(
        ObjectMapper objectMapper,
        @Value("${platform.mqtt.enabled:false}") boolean enabled,
        @Value("${platform.mqtt.broker-url:tcp://localhost:1883}") String brokerUrl,
        @Value("${platform.mqtt.tenant-id:default}") String tenantId,
        @Value("${platform.mqtt.client-id:industrial-platform-pub}") String clientId,
        @Value("${platform.mqtt.offline-buffer-dir:data/mqtt-buffer}") String bufferDir,
        @Value("${platform.mqtt.offline-buffer-max-mb:500}") long maxMb
    ) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.brokerUrl = brokerUrl;
        this.tenantId = tenantId;
        this.clientId = clientId;
        this.diskBuffer = new BoundedDiskBuffer(Path.of(bufferDir, "outbound.buf"), maxMb);
    }

    @PostConstruct
    public void init() {
        if (!enabled) {
            log.info("MQTT outbound publisher is disabled (platform.mqtt.enabled=false)");
            return;
        }
        tryConnect();
    }

    @Override
    public String consumerName() {
        return "mqtt-outbound";
    }

    @Override
    public void onTagData(TagDataBatch batch) {
        if (!enabled) {
            return;
        }
        String topic = String.format(
            "industrial/v1/%s/%s/datasources/%s/groups/%s/telemetry",
            tenantId, batch.projectId(), batch.dataSourceId(), batch.groupId()
        );
        String payload = buildTelemetryPayload(batch);
        if (payload == null) {
            return;
        }
        publishOrBuffer(new BufferedMessage(topic, 0, false, payload));
    }

    @Scheduled(fixedDelay = 15_000L)
    public void maintainConnectionAndReplay() {
        if (!enabled) {
            return;
        }
        synchronized (publishLock) {
            if (client == null || !client.isConnected()) {
                tryConnect();
            }
            if (client != null && client.isConnected()) {
                List<BufferedMessage> buffered = diskBuffer.drainAll();
                for (int i = 0; i < buffered.size(); i++) {
                    if (!publishDirect(buffered.get(i))) {
                        for (int j = i; j < buffered.size(); j++) {
                            diskBuffer.append(buffered.get(j));
                        }
                        break;
                    }
                }
            }
        }
    }

    private void publishOrBuffer(BufferedMessage msg) {
        synchronized (publishLock) {
            if (client != null && client.isConnected() && publishDirect(msg)) {
                return;
            }
            diskBuffer.append(msg);
        }
    }

    private boolean publishDirect(BufferedMessage msg) {
        try {
            MqttMessage mqttMsg = new MqttMessage(msg.payload().getBytes(StandardCharsets.UTF_8));
            mqttMsg.setQos(msg.qos());
            mqttMsg.setRetained(msg.retain());
            client.publish(msg.topic(), mqttMsg);
            return true;
        } catch (Exception e) {
            log.debug("MQTT publish failed, buffering offline: {}", e.getMessage());
            return false;
        }
    }

    private synchronized void tryConnect() {
        try {
            if (client == null) {
                client = new MqttClient(brokerUrl, clientId, new MemoryPersistence());
            }
            if (!client.isConnected()) {
                MqttConnectOptions opts = new MqttConnectOptions();
                opts.setAutomaticReconnect(true);
                opts.setCleanSession(true);
                opts.setConnectionTimeout(5);
                client.connect(opts);
                log.info("Connected MQTT outbound broker: {}", brokerUrl);
            }
        } catch (Exception e) {
            log.warn("MQTT broker unavailable ({}): {}", brokerUrl, e.getMessage());
        }
    }

    private String buildTelemetryPayload(TagDataBatch batch) {
        try {
            List<Map<String, Object>> vals = new ArrayList<>(batch.values().size());
            for (TagValue tv : batch.values()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("tagId", tv.tagId());
                item.put("valueType", tv.valueType().name());
                item.put("rawValue", tv.rawValue());
                item.put("engineeringValue", tv.engineeringValue());
                item.put("quality", tv.quality().name());
                item.put("sourceTimestamp", tv.sourceTimestamp() == null ? null : tv.sourceTimestamp().toString());
                item.put("receivedTimestamp", tv.receivedTimestamp().toString());
                vals.add(item);
            }
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("schemaVersion", "1.0");
            root.put("messageId", UUID.randomUUID().toString());
            root.put("tenantId", tenantId);
            root.put("projectId", batch.projectId());
            root.put("dataSourceId", batch.dataSourceId());
            root.put("groupId", batch.groupId());
            root.put("timestamp", (batch.batchTimestamp() == null ? Instant.now() : batch.batchTimestamp()).toString());
            root.put("values", vals);
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            return null;
        }
    }

    @PreDestroy
    public void shutdown() {
        if (client != null) {
            try {
                if (client.isConnected()) {
                    client.disconnect();
                }
                client.close();
            } catch (Exception ignored) {
            }
        }
    }
}
