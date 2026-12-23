package com.industrial.mqtt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 有界本地磁盘离线缓存队列：断网时暂存待发 MQTT 遥测，超出容量上限时按策略丢弃最旧记录，避免撑爆磁盘。
 */
public class BoundedDiskBuffer {
    private static final Logger log = LoggerFactory.getLogger(BoundedDiskBuffer.class);

    public record BufferedMessage(String topic, int qos, boolean retain, String payload) {}

    private final Path bufferFile;
    private final long maxBytes;
    private final AtomicLong droppedCount = new AtomicLong();

    public BoundedDiskBuffer(Path bufferFile, long maxMb) {
        this.bufferFile = bufferFile;
        this.maxBytes = Math.max(1L, maxMb) * 1024L * 1024L;
    }

    public synchronized void append(BufferedMessage msg) {
        try {
            Path parent = bufferFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (Files.exists(bufferFile) && Files.size(bufferFile) >= maxBytes) {
                trimOldestHalf();
            }
            String line = msg.qos() + "|" + msg.retain() + "|" + msg.topic() + "|" + msg.payload().replace("\n", " ") + "\n";
            Files.writeString(bufferFile, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            droppedCount.incrementAndGet();
            log.warn("Failed to append MQTT offline buffer: {}", e.getMessage());
        }
    }

    public synchronized List<BufferedMessage> drainAll() {
        if (!Files.exists(bufferFile)) {
            return List.of();
        }
        try {
            List<String> lines = Files.readAllLines(bufferFile, StandardCharsets.UTF_8);
            Files.deleteIfExists(bufferFile);
            List<BufferedMessage> out = new ArrayList<>(lines.size());
            for (String line : lines) {
                String[] parts = line.split("\\|", 4);
                if (parts.length == 4) {
                    out.add(new BufferedMessage(parts[2], Integer.parseInt(parts[0]), Boolean.parseBoolean(parts[1]), parts[3]));
                }
            }
            return out;
        } catch (Exception e) {
            log.warn("Failed to drain MQTT offline buffer: {}", e.getMessage());
            return List.of();
        }
    }

    public long getDroppedCount() {
        return droppedCount.get();
    }

    private void trimOldestHalf() throws IOException {
        long totalLines = 0L;
        try (BufferedReader reader = Files.newBufferedReader(bufferFile, StandardCharsets.UTF_8)) {
            while (reader.readLine() != null) {
                totalLines++;
            }
        }
        long keepFrom = totalLines / 2L;
        droppedCount.addAndGet(keepFrom);

        Path parent = bufferFile.getParent();
        Path tempFile = parent != null
            ? Files.createTempFile(parent, "outbound-trim-", ".tmp")
            : Files.createTempFile("outbound-trim-", ".tmp");
        try {
            try (BufferedReader reader = Files.newBufferedReader(bufferFile, StandardCharsets.UTF_8);
                 BufferedWriter writer = Files.newBufferedWriter(tempFile, StandardCharsets.UTF_8)) {
                String line;
                long idx = 0L;
                while ((line = reader.readLine()) != null) {
                    if (idx++ >= keepFrom) {
                        writer.write(line);
                        writer.newLine();
                    }
                }
            }
            Files.move(tempFile, bufferFile, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }
}
