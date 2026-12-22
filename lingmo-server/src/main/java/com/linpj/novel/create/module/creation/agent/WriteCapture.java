package com.linpj.novel.create.module.creation.agent;

import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;

import java.util.concurrent.atomic.AtomicLong;

/** 半截稿抓取器：流中断时持有已到达的正文与已观测 token，供断点续写使用。 */
public final class WriteCapture {

    /** 已抓取正文缓冲 */
    private final StringBuilder text = new StringBuilder();

    /** 已观测 token 总量（网关回传 usage 时更新，未回传时由调用方估算） */
    private final AtomicLong tokens = new AtomicLong();

    /** 追加一个流式 chunk（空 chunk 忽略；public 供跨包执行器与测试接缝使用） */
    public void append(String chunk) {
        if (chunk != null && !chunk.isEmpty()) {
            text.append(chunk);
        }
    }

    /** 从响应观测 token 用量（口径与 WriterAgent.captureUsage 一致：取最后一次正数总量） */
    void observe(ChatResponse response) {
        if (response == null || response.getMetadata() == null) {
            return;
        }
        Usage usage = response.getMetadata().getUsage();
        if (usage != null && usage.getTotalTokens() != null && usage.getTotalTokens() > 0) {
            tokens.set(usage.getTotalTokens());
        }
    }

    /** 已抓取正文全文 */
    public String text() {
        return text.toString();
    }

    /** 已观测 token 总量 */
    public long tokens() {
        return tokens.get();
    }
}
