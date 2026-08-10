package com.apm.server.analyzer;

import com.apm.protocol.trace.SpanObject;

/**
 * Disruptor 事件对象 —— 承载一个 Span 数据
 */
public class SpanEvent {

    private String serviceName;
    private String serviceInstance;
    private SpanObject spanObject;

    public void set(String serviceName, String serviceInstance, SpanObject spanObject) {
        this.serviceName = serviceName;
        this.serviceInstance = serviceInstance;
        this.spanObject = spanObject;
    }

    public void clear() {
        this.serviceName = null;
        this.serviceInstance = null;
        this.spanObject = null;
    }

    public String getServiceName() { return serviceName; }
    public String getServiceInstance() { return serviceInstance; }
    public SpanObject getSpanObject() { return spanObject; }
}
