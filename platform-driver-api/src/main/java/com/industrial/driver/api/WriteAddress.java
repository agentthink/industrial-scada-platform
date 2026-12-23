package com.industrial.driver.api;

import java.util.Map;

public record WriteAddress(String bindingId, String address, Map<String, Object> options) {}
