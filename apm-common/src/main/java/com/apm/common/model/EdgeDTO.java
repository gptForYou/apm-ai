package com.apm.common.model;

import java.io.Serializable;

public class EdgeDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String source;
    private String target;
    private long cpm;
    private double avgLatency;
    private double errorRate;

    public EdgeDTO() {
    }

    public EdgeDTO(String source, String target, long cpm, double avgLatency, double errorRate) {
        this.source = source;
        this.target = target;
        this.cpm = cpm;
        this.avgLatency = avgLatency;
        this.errorRate = errorRate;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getTarget() {
        return target;
    }

    public void setTarget(String target) {
        this.target = target;
    }

    public long getCpm() {
        return cpm;
    }

    public void setCpm(long cpm) {
        this.cpm = cpm;
    }

    public double getAvgLatency() {
        return avgLatency;
    }

    public void setAvgLatency(double avgLatency) {
        this.avgLatency = avgLatency;
    }

    public double getErrorRate() {
        return errorRate;
    }

    public void setErrorRate(double errorRate) {
        this.errorRate = errorRate;
    }
}
