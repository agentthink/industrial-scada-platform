package com.industrial.pipeline;

import com.industrial.common.model.TagDataBatch;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 进程内数据分发管线：
 * 为每个 TagDataConsumer 分配独立的有界队列与消费线程，慢消费者积压时按有界策略丢弃最旧批次，绝不阻塞 PLC 采集线程。
 */
@Service
public class TagDataPipeline implements TagDataPublisher {
    private static final Logger log = LoggerFactory.getLogger(TagDataPipeline.class);

    private final List<TagDataConsumer> consumers;
    private final int queueCapacity;
    private final Map<String, ConsumerWorker> workers = new ConcurrentHashMap<>();
    private ExecutorService executor;

    public TagDataPipeline(
        List<TagDataConsumer> consumers,
        @Value("${platform.pipeline.consumer-queue-capacity:2048}") int queueCapacity
    ) {
        this.consumers = consumers == null ? List.of() : consumers;
        this.queueCapacity = Math.max(64, queueCapacity);
    }

    @PostConstruct
    public void start() {
        if (consumers.isEmpty()) {
            log.info("TagDataPipeline started with 0 consumers");
            return;
        }
        executor = Executors.newFixedThreadPool(consumers.size());
        for (TagDataConsumer consumer : consumers) {
            ConsumerWorker worker = new ConsumerWorker(consumer, queueCapacity);
            workers.put(consumer.consumerName(), worker);
            executor.submit(worker::runLoop);
            log.info("Registered pipeline consumer={} queueCapacity={}", consumer.consumerName(), queueCapacity);
        }
    }

    @Override
    public void publish(TagDataBatch batch) {
        if (batch == null || batch.values() == null || batch.values().isEmpty()) {
            return;
        }
        for (ConsumerWorker worker : workers.values()) {
            worker.enqueue(batch);
        }
    }

    public Map<String, ConsumerMetrics> metrics() {
        Map<String, ConsumerMetrics> result = new ConcurrentHashMap<>();
        for (Map.Entry<String, ConsumerWorker> entry : workers.entrySet()) {
            ConsumerWorker w = entry.getValue();
            result.put(entry.getKey(), new ConsumerMetrics(w.queue.size(), w.processed.get(), w.dropped.get()));
        }
        return result;
    }

    @PreDestroy
    public void stop() {
        for (ConsumerWorker worker : workers.values()) {
            worker.running = false;
        }
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    public record ConsumerMetrics(int queueDepth, long processedBatches, long droppedBatches) {}

    private static final class ConsumerWorker {
        final TagDataConsumer consumer;
        final BlockingQueue<TagDataBatch> queue;
        final AtomicLong processed = new AtomicLong();
        final AtomicLong dropped = new AtomicLong();
        volatile boolean running = true;

        ConsumerWorker(TagDataConsumer consumer, int capacity) {
            this.consumer = consumer;
            this.queue = new ArrayBlockingQueue<>(capacity);
        }

        synchronized void enqueue(TagDataBatch batch) {
            if (!queue.offer(batch)) {
                // 有界溢出策略：淘汰最旧批次，保障最新数据与采集线程不阻塞
                if (queue.poll() != null) {
                    dropped.incrementAndGet();
                }
                if (!queue.offer(batch)) {
                    dropped.incrementAndGet();
                }
            }
        }

        void runLoop() {
            while (running && !Thread.currentThread().isInterrupted()) {
                try {
                    TagDataBatch batch = queue.take();
                    consumer.onTagData(batch);
                    processed.incrementAndGet();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    log.error("Pipeline consumer={} failed processing batch", consumer.consumerName(), e);
                }
            }
        }
    }
}
