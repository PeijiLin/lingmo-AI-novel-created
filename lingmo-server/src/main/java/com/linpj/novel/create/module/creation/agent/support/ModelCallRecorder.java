package com.linpj.novel.create.module.creation.agent.support;

import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelUsage;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.core.Ordered;
import reactor.core.publisher.Flux;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 模型调用录制 advisor（v2.0 设计 6.1：录制回放一等测试能力）
 *
 * - 每个阻塞型 Agent（Planner/Critic/Polisher/Extraction）各挂一个实例，agent 名在构造时固定
 * - order 取最低优先级：排在 advisor 链最内层（最贴近模型），记录的是其他 advisor
 *   （记忆注入/RAG 增强后）的最终 prompt——回放才有确定性
 * - 失败调用同样记录（error 字段），便于 S1 探针统计结构化输出失败样本
 * - 同时实现 CallAdvisor + StreamAdvisor：阻塞调用逐条记录，流式调用在完成时聚合增量文本记录一条，
 *   失败时记录 error 并原样传播错误
 * - 禁用录制时为直通透传，零开销
 *
 * @author HL
 */
public class ModelCallRecorder implements CallAdvisor, StreamAdvisor {

    /** 智能体名称 */
    private final String agentName;
    /** 调用日志 */
    private final ModelCallLog callLog;

    public ModelCallRecorder(String agentName, ModelCallLog callLog) {
        this.agentName = agentName;
        this.callLog = callLog;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        long start = System.currentTimeMillis();
        try {
            ChatClientResponse response = chain.nextCall(request);
            var usage = BookModelUsage.current();
            if (usage != null && response != null) {
                usage.observe(response.chatResponse());
            }
            callLog.record(agentName, request, response,
                    System.currentTimeMillis() - start, null);
            return response;
        } catch (RuntimeException e) {
            callLog.record(agentName, request, null,
                    System.currentTimeMillis() - start, e);
            throw e;
        }
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return Flux.defer(() -> {
            long start = System.currentTimeMillis();
            StringBuilder aggregated = new StringBuilder();
            AtomicReference<ChatClientResponse> lastResponse = new AtomicReference<>();
            // 订阅时捕获 ThreadLocal，避免流式切换线程后丢失预算作用域；单次流内覆盖末次 usage，终结时只入账一次
            BookModelUsage.Capture usage = BookModelUsage.current();
            BookModelUsage.StreamTracker tracker = usage == null ? null : usage.beginStream();
            return chain.nextStream(request)
                    .doOnNext(response -> {
                        if (response == null) {
                            return;
                        }
                        lastResponse.set(response);
                        ChatResponse chatResponse = response.chatResponse();
                        if (chatResponse != null) {
                            if (tracker != null) {
                                tracker.onChunk(chatResponse);
                            }
                            String chunk = WriterAgent.extractText(chatResponse);
                            if (chunk != null) {
                                aggregated.append(chunk);
                            }
                        }
                    })
                    .doOnComplete(() -> callLog.record(agentName, request,
                            aggregateStreamResponse(lastResponse.get(), aggregated.toString()),
                            System.currentTimeMillis() - start, null))
                    .doOnError(error -> callLog.record(agentName, request, null,
                            System.currentTimeMillis() - start,
                            error instanceof Exception exception ? exception : new RuntimeException(error)))
                    // doOnTerminate 在向下游传播 onComplete/onError 前提交用量，避免异步流唤醒 block() 后才执行 doFinally；
                    // 保留 doFinally 兜底 CANCEL 信号，AtomicBoolean 确保只入账一次
                    .doOnTerminate(() -> {
                        if (tracker != null) {
                            tracker.finish();
                        }
                    })
                    .doFinally(signal -> {
                        if (tracker != null) {
                            tracker.finish();
                        }
                    });
        });
    }

    /** 聚合流式增量响应：文本合并，沿用最后一个 chunk 的元数据（含 usage/model） */
    private static ChatClientResponse aggregateStreamResponse(ChatClientResponse last, String text) {
        if (last == null || last.chatResponse() == null) {
            return last;
        }
        ChatResponse raw = last.chatResponse();
        ChatResponse merged = new ChatResponse(
                List.of(new Generation(new AssistantMessage(text == null ? "" : text))),
                raw.getMetadata());
        return ChatClientResponse.builder()
                .chatResponse(merged)
                .context(last.context() == null ? new HashMap<>() : last.context())
                .build();
    }

    @Override
    public String getName() {
        // 固定名（Spring AI advisor 以 name 标识；agent 身份保留在实例字段与录制条目里）
        return "ModelCallRecorder";
    }

    @Override
    public int getOrder() {
        // 必须严格小于 ChatModelCallAdvisor 的 LOWEST_PRECEDENCE（Spring AI 1.1.2 源码实证）：
        // 同值 tie 时框架建链把模型调用 advisor 排在同值 recorder 之前并直接终止链，
        // 导致 recorder 永不被调用（静默丢录制）。-1 后可真实处于「最贴近模型」位置。
        return Ordered.LOWEST_PRECEDENCE - 1;
    }
}
