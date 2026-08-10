package com.apm.common.model;

import java.io.Serializable;

public class NodeDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String id;
    private String name;
    private String type;
    private boolean real;
    private long cpm;
    private double avgLatency;
    private double errorRate;

    public NodeDTO() {
    }

    public NodeDTO(String id, String name, String type, boolean real, long cpm) {
        this.id = id;
        this.name = name;
        this.type = type;
        this.real = real;
        this.cpm = cpm;
        this.avgLatency = 0;
        this.errorRate = 0;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public boolean isReal() {
        return real;
    }

    public void setReal(boolean real) {
        this.real = real;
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
