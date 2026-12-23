package com.industrial.connection;

import com.industrial.common.exception.PlatformException;
import com.industrial.driver.api.IndustrialDriver;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 协议驱动注册表：按 driverId 为每个 DataSource 创建独立的驱动实例。
 */
@Component
public class DriverRegistry {
    private final Map<String, Supplier<IndustrialDriver>> factories = new ConcurrentHashMap<>();

    public void register(String driverId, Supplier<IndustrialDriver> factory) {
        factories.put(driverId, factory);
    }

    public IndustrialDriver createDriver(String driverId) {
        Supplier<IndustrialDriver> factory = factories.get(driverId);
        if (factory == null) {
            throw new PlatformException("DRIVER_NOT_FOUND", "No driver registered for id: " + driverId);
        }
        return factory.get();
    }

    public Set<String> registeredDriverIds() {
        return Set.copyOf(factories.keySet());
    }
}
