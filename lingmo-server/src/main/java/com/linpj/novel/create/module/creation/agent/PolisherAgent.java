package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.agent.context.AssembledPrompt;
import com.linpj.novel.create.module.creation.agent.context.ContextLayer;
import com.linpj.novel.create.module.creation.agent.context.PromptAssembler;
import com.linpj.novel.create.module.creation.agent.context.PromptSection;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatOptions;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.common.gateway.ChatClientFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 审校编辑 Agent（REFINED 模式第 4 阶段）
 *
 * - 职责：文风统一、冗余删减、收尾润色
 * - 硬约束：不得改动情节与设定、人物言行与事实（prompt 硬约束 + Critic 复核双保险）
 * - 剥离正文中的内联伏笔标记 <!--plot:-->，输出干净终稿（设计 5.3）
 * - 流式输出；无记忆
 *
 * @author HL
 */
@Service
public class PolisherAgent {

    /** Polisher 单次润色结果（干净终稿 + token 用量） */
    public record PolishResult(String text, long tokens) {
    }

    /** Polisher wall-clock 超时（对齐 Writer 180s） */
    private static final Duration POLISH_TIMEOUT = Duration.ofSeconds(180);

    /** 对话客户端 */
    private final ChatClient chatClient;
    /** 网关 */
    private final LlmGateway gateway;
    /** 上下文装配器（null = 旧拼接路径；setter 注入。润色无 Context 载体，manifest 本期不落盘） */
    private PromptAssembler assembler;
    /** 流式响应是否默认请求回传 usage（默认开启，便于真实 token 计量） */
    private boolean streamUsageEnabled = true;

    /** 装配器 setter 注入（总开关关时置 null 走旧拼接） */
    @Autowired
    void setAssembler(PromptAssembler assembler,
                      @Value("${novel.pipeline.context-assembler.enabled:false}") boolean assemblerEnabled) {
        this.assembler = assemblerEnabled ? assembler : null;
    }

    /** 流式 usage 开关 setter 注入 */
    @Autowired
    void setStreamUsageEnabled(@Value("${novel.llm.stream-usage.enabled:true}") boolean streamUsageEnabled) {
        this.streamUsageEnabled = streamUsageEnabled;
    }

    /** 测试直装装配器 */
    void setAssemblerForTest(PromptAssembler assembler) {
        this.assembler = assembler;
    }

    /** 测试覆盖流式 usage 开关 */
    void setStreamUsageEnabledForTest(boolean streamUsageEnabled) {
        this.streamUsageEnabled = streamUsageEnabled;
    }

    public PolisherAgent(LlmGateway gateway) {
        // 无记忆 ChatClient：润色是单次转换任务
        this.gateway = gateway;
        this.chatClient = ChatClientFactory.plain(gateway.chatModel(ModelTask.PIPELINE));
    }

    /** 平台引用复用构造期客户端；用户自配引用经网关现建。 */
    private ChatClient clientFor(ModelRef ref) {
        if (ref == null || ref.isPlatform()) {
            return chatClient;
        }
        return ChatClientFactory.plain(gateway.chatModel(ModelTask.PIPELINE, ref));
    }

    /**
     * 润色终稿
     *
     * @param draft   通过审查的正文（可能含内联伏笔标记）
     * @param style   风格要求（可空）
     * @param onChunk 增量内容回调（SSE content 事件）
     */
    public PolishResult polish(String draft, String style, Consumer<String> onChunk) {
        return polish(draft, style, null, onChunk);
    }

    /** 带模型引用的润色（编排器按本次运行的引用调用；无引用与上方旧签名等价）。 */
    public PolishResult polish(String draft, String style, ModelRef ref, Consumer<String> onChunk) {
        StringBuilder aggregated = new StringBuilder();
        AtomicLong tokens = new AtomicLong();

        AssembledPrompt assembled = assembler == null ? null : assembler.assemble("polisher", List.of(
                new PromptSection("contract.polishRules", ContextLayer.L0_CONTRACT, PromptSection.Target.SYSTEM,
                        PromptSection.Role.REQUIRED, 100, buildSystemPrompt(style)),
                new PromptSection("call.draft", ContextLayer.L3_CALL, PromptSection.Target.USER,
                        PromptSection.Role.REQUIRED, 100, buildUserPrompt(draft))));
        ChatClient.ChatClientRequestSpec spec = clientFor(ref).prompt()
                .system(assembled != null ? assembled.system() : buildSystemPrompt(style))
                .user(assembled != null ? assembled.user() : buildUserPrompt(draft));
        if (streamUsageEnabled) {
            spec.options(OpenAiChatOptions.builder().streamUsage(true).build());
        }
        spec.stream()
                .chatResponse()
                .doOnNext(response -> {
                    String chunk = WriterAgent.extractText(response);
                    if (chunk != null && !chunk.isEmpty()) {
                        aggregated.append(chunk);
                        if (onChunk != null) {
                            onChunk.accept(chunk);
                        }
                    }
                    WriterAgent.captureUsage(response, tokens);
                })
                .blockLast(POLISH_TIMEOUT);

        long totalTokens = tokens.get() > 0 ? tokens.get() : WriterAgent.estimateTokens(aggregated.toString());
        return new PolishResult(aggregated.toString(), totalTokens);
    }

    /** 构建系统提示词 */
    private String buildSystemPrompt(String style) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("""
                你是资深审校编辑。对正文进行收尾润色：统一文风、删减冗余、提升表达质量。

                【硬约束（违反即废稿）】
                1. 不得改动情节走向、事件顺序与因果关系。
                2. 不得改动世界观设定、人物设定与人物言行的含义。
                3. 不得增删事实信息（人物获知的信息、物品、伤势、时间点等）。
                4. 不得新增或删除任何情节元素。
                5. 移除正文中所有 <!--plot: ...--> 标记（直接删除，不保留任何痕迹）。
                6. 直接输出润色后的完整正文，不要输出说明、标题或任何解释性文字。
                """);
        if (style != null && !style.isBlank()) {
            prompt.append("\n【文风基准】\n保持 ").append(style).append(" 的写作风格。\n");
        }
        return prompt.toString();
    }

    /** 构建用户提示词 */
    private String buildUserPrompt(String draft) {
        return "【待润色正文】\n" + draft;
    }
}
