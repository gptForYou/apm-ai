package com.apm.common.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class TopologyDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private List<NodeDTO> nodes;
    private List<EdgeDTO> edges;

    public TopologyDTO() {
        this.nodes = new ArrayList<>();
        this.edges = new ArrayList<>();
    }

    public TopologyDTO(List<NodeDTO> nodes, List<EdgeDTO> edges) {
        this.nodes = nodes;
        this.edges = edges;
    }

    public List<NodeDTO> getNodes() {
        return nodes;
    }

    public void setNodes(List<NodeDTO> nodes) {
        this.nodes = nodes;
    }

    public List<EdgeDTO> getEdges() {
        return edges;
    }

    public void setEdges(List<EdgeDTO> edges) {
        this.edges = edges;
    }
}
