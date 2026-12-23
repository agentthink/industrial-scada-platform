package com.industrial.bootstrap.metrics;

import com.industrial.pipeline.TagDataPipeline;
import com.industrial.pipeline.TagDataPipeline.ConsumerMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 暴露平台关键运行指标（管线队列深度、处理批次、溢出丢弃数）至 Actuator/Prometheus。
 */
@Configuration
public class PlatformMetricsConfig {

    @Bean
    public MeterBinder pipelineMetricsBinder(TagDataPipeline pipeline) {
        return (MeterRegistry registry) -> pipeline.metrics().forEach((name, m) -> {
            Gauge.builder("industrial.pipeline.queue.depth", pipeline,
                    p -> {
                        ConsumerMetrics cm = p.metrics().get(name);
                        return cm == null ? 0 : cm.queueDepth();
                    })
                .tag("consumer", name)
                .register(registry);

            Gauge.builder("industrial.pipeline.batches.dropped", pipeline,
                    p -> {
                        ConsumerMetrics cm = p.metrics().get(name);
                        return cm == null ? 0 : cm.droppedBatches();
                    })
                .tag("consumer", name)
                .register(registry);
        });
    }
}
