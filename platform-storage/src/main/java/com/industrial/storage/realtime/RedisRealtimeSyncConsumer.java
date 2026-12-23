package com.industrial.storage.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.pipeline.TagDataConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 异步将实时快照同步至 Redis，供多客户端共享与服务重启恢复使用。
 */
@Component
public class RedisRealtimeSyncConsumer implements TagDataConsumer {
    private static final Logger log = LoggerFactory.getLogger(RedisRealtimeSyncConsumer.class);
    private static final String KEY_PREFIX = "industrial:tag:rt:";

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisRealtimeSyncConsumer(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public String consumerName() {
        return "redis-realtime-sync";
    }

    @Override
    public void onTagData(TagDataBatch batch) {
        try {
            Map<String, String> kv = new HashMap<>(batch.values().size());
            for (TagValue tv : batch.values()) {
                kv.put(KEY_PREFIX + tv.tagId(), objectMapper.writeValueAsString(tv));
            }
            if (!kv.isEmpty()) {
                long ttlSeconds = Duration.ofHours(24).toSeconds();
                redis.executePipelined((RedisCallback<Object>) connection -> {
                    for (Map.Entry<String, String> entry : kv.entrySet()) {
                        connection.stringCommands().setEx(
                            entry.getKey().getBytes(StandardCharsets.UTF_8),
                            ttlSeconds,
                            entry.getValue().getBytes(StandardCharsets.UTF_8)
                        );
                    }
                    return null;
                });
            }
        } catch (Exception e) {
            log.warn("Redis realtime sync failed (ignored on hot path): {}", e.getMessage());
        }
    }
}
