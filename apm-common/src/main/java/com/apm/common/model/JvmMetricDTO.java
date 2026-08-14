package com.apm.common.model;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/**
 * JVM 指标数据模型 —— 一个指标采样点
 */
public class JvmMetricDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;
    private String serviceName;
    private String serviceInstance;
    private long timestamp;
    private String name;
    private double value;
    private Map<String, String> tags = new HashMap<>();

    public JvmMetricDTO() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getServiceName() {
        return serviceName;
    }

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    public String getServiceInstance() {
        return serviceInstance;
    }

    public void setServiceInstance(String serviceInstance) {
        this.serviceInstance = serviceInstance;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public double getValue() {
        return value;
    }

    public void setValue(double value) {
        this.value = value;
    }

    public Map<String, String> getTags() {
        return tags;
    }

    public void setTags(Map<String, String> tags) {
        this.tags = tags;
    }
}