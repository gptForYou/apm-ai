package com.apm.server.agentscope;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.message.Msg;

import java.util.function.Consumer;

/**
 * 采集 HarnessAgent 事件流中的最终结果与 Token 使用量。
 *
 * <p>仅依赖 AgentScope 核心事件类型，供 AI 分析与后续修复侧复用。</p>
 */
public class AgentScopeStreamCollector implements Consumer<AgentEvent> {

    private final AgentScopeUsage usage = new AgentScopeUsage();
    private volatile String finalText;
    private volatile Msg finalMessage;
    private volatile int modelCalls;

    @Override
    public void accept(AgentEvent event) {
        if (event instanceof ModelCallEndEvent modelCall) {
            usage.add(modelCall.getUsage());
            modelCalls++;
        } else if (event instanceof AgentResultEvent result) {
            Msg msg = result.getResult();
            if (msg != null) {
                finalMessage = msg;
                String text = msg.getTextContent();
                if (text != null && !text.isEmpty()) {
                    finalText = text;
                }
            }
        }
    }

    public AgentScopeUsage getUsage() {
        return usage;
    }

    public String getFinalText() {
        return finalText;
    }

    public Msg getFinalMessage() {
        return finalMessage;
    }

    public int getModelCalls() {
        return modelCalls;
    }
}
