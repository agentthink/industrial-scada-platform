package com.industrial.pipeline;

import com.industrial.common.model.TagDataBatch;

/**
 * 内部数据管线消费者接口（Realtime / History / Alarm / Stats / WebSocket / MQTT 均实现此接口）。
 */
public interface TagDataConsumer {
    String consumerName();

    void onTagData(TagDataBatch batch);
}
