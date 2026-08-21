package com.apm.server.ai.prompt;

/**
 * Prompt template interface.
 */
public interface PromptTemplate {

    /** System prompt for the LLM */
    String systemPrompt();

    /** Format user message with data */
    String formatUserMessage(Object... args);
}
