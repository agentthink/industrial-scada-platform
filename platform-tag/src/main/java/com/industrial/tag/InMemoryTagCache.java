package com.industrial.tag;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagValue;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Optional;

/**
 * 进程内热路径权威实时快照缓存。
 * 断线或采集失败时保留最后一次已知工程值供参考，同时强制更新质量码与接收时间。
 */
@Component
public class InMemoryTagCache {
    private final Cache<String, TagValue> cache = Caffeine.newBuilder()
        .maximumSize(100_000)
        .build();

    public void put(TagValue incoming) {
        if (incoming.quality() != QualityCode.GOOD && incoming.engineeringValue() == null) {
            TagValue previous = cache.getIfPresent(incoming.tagId());
            if (previous != null) {
                TagValue preserved = new TagValue(
                    incoming.tagId(),
                    previous.rawValue(),
                    previous.engineeringValue(),
                    incoming.valueType(),
                    incoming.quality(),
                    incoming.sourceTimestamp(),
                    incoming.receivedTimestamp(),
                    incoming.sourceId(),
                    incoming.errorCode()
                );
                cache.put(incoming.tagId(), preserved);
                return;
            }
        }
        cache.put(incoming.tagId(), incoming);
    }

    public Optional<TagValue> get(String tagId) {
        return Optional.ofNullable(cache.getIfPresent(tagId));
    }

    public Collection<TagValue> snapshotAll() {
        return cache.asMap().values();
    }
}
