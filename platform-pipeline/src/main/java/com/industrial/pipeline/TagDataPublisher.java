package com.industrial.pipeline;

import com.industrial.common.model.TagDataBatch;

/**
 * 内部数据管线发布入口。
 */
public interface TagDataPublisher {
    void publish(TagDataBatch batch);
}
