package com.industrial.pipeline;

import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.common.model.ValueType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class TagDataPipelineTest {

    @Test
    void slowConsumerShouldNotBlockPublisherOrFastConsumer() throws InterruptedException {
        CountDownLatch fastLatch = new CountDownLatch(100);
        TagDataConsumer slowConsumer = new TagDataConsumer() {
            @Override public String consumerName() { return "slow"; }
            @Override public void onTagData(TagDataBatch batch) {
                try { Thread.sleep(50); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }
        };
        TagDataConsumer fastConsumer = new TagDataConsumer() {
            @Override public String consumerName() { return "fast"; }
            @Override public void onTagData(TagDataBatch batch) { fastLatch.countDown(); }
        };

        TagDataPipeline pipeline = new TagDataPipeline(List.of(slowConsumer, fastConsumer), 64);
        pipeline.start();
        try {
            long start = System.currentTimeMillis();
            for (int i = 0; i < 100; i++) {
                pipeline.publish(new TagDataBatch("p1", "ds1", "g1", Instant.now(), List.of(
                    new TagValue("t1", i, i, ValueType.INT32, QualityCode.GOOD, null, Instant.now(), "ds1", null)
                )));
            }
            long publishElapsed = System.currentTimeMillis() - start;
            assertTrue(publishElapsed < 500, "Publisher must not be blocked by slow consumer");
            assertTrue(fastLatch.await(2, TimeUnit.SECONDS), "Fast consumer should finish promptly");
            assertTrue(pipeline.metrics().get("slow").droppedBatches() > 0, "Slow consumer should drop overflow batches");
        } finally {
            pipeline.stop();
        }
    }
}
