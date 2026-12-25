package com.tomato.live.support;

/**
 * Turns tool results into text. An LLM-backed bean can replace the default by registering with
 * {@code @ConditionalOnProperty(name = "app.support.composer", havingValue = "llm")} and setting
 * APP_SUPPORT_COMPOSER=llm. It receives only these facts.
 */
public interface AnswerComposer {
    String compose(Intent intent, SupportFacts facts);
}
