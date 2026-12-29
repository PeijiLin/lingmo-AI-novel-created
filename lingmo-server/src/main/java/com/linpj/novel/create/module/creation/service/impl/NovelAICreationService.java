package com.linpj.novel.create.module.creation.service.impl;

import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;
import com.linpj.novel.create.module.creation.security.StreamGuard;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import com.linpj.novel.create.module.creation.security.StreamSensitiveHitException;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.springframework.ai.chat.memory.ChatMemory.CONVERSATION_ID;

/**
 * @author HL
 */
@Service
public class NovelAICreationService {

    /** 默认流式超时时间（秒）：防止旧入口 SSE 无界挂起 */
    private static final long DEFAULT_STREAM_TIMEOUT_SECONDS = 180L;

    /** 默认流式超时时间 */
    private static final Duration DEFAULT_STREAM_TIMEOUT = Duration.ofSeconds(DEFAULT_STREAM_TIMEOUT_SECONDS);

    /** 对话客户端 */
    private final ChatClient chatClient;
    /** 角色卡片服务 */
    private final CharacterCardsService characterCardsService; // 注入人物卡服务

    /** 创建书籍服务 */
    private final CreateBookService createBookService;

    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;

    /** RAG 挂载门面（开关 + embedding 已配置双条件统一在工厂内判断） */
    private final RagAdvisorFactory ragAdvisorFactory;

    /** 流式安全门（命中即断，防止敏感词跨分片下发） */
    private final StreamSafetyGate streamSafetyGate;

    /** 流式输出超时上限 */
    private final Duration streamTimeout;


    /** 兼容既有测试装配：不挂流式安全门，默认 180s 超时 */
    public NovelAICreationService(ChatClient chatClient, CharacterCardsService characterCardsService,
                                  CreateBookService createBookService, BookInfoService bookInfoService,
                                  RagAdvisorFactory ragAdvisorFactory) { // 注入服务
        this(chatClient, characterCardsService, createBookService, bookInfoService, ragAdvisorFactory,
                null, DEFAULT_STREAM_TIMEOUT);
    }

    @Autowired
    public NovelAICreationService(ChatClient chatClient, CharacterCardsService characterCardsService,
                                  CreateBookService createBookService, BookInfoService bookInfoService,
                                  RagAdvisorFactory ragAdvisorFactory, StreamSafetyGate streamSafetyGate,
                                  @Value("${novel.pipeline.legacy-stream-timeout-seconds:180}") long streamTimeoutSeconds) {
        this(chatClient, characterCardsService, createBookService, bookInfoService, ragAdvisorFactory,
                streamSafetyGate,
                streamTimeoutSeconds >= 1 ? Duration.ofSeconds(streamTimeoutSeconds) : DEFAULT_STREAM_TIMEOUT);
    }

    NovelAICreationService(ChatClient chatClient, CharacterCardsService characterCardsService,
                           CreateBookService createBookService, BookInfoService bookInfoService,
                           RagAdvisorFactory ragAdvisorFactory, StreamSafetyGate streamSafetyGate,
                           Duration streamTimeout) {
        this.characterCardsService = characterCardsService;
        // 构建 ChatClient，整合 RAG 和对话记忆
        this.chatClient = chatClient;
        this.createBookService = createBookService;
        this.bookInfoService = bookInfoService;
        this.ragAdvisorFactory = ragAdvisorFactory;
        this.streamSafetyGate = streamSafetyGate;
        this.streamTimeout = (streamTimeout == null || streamTimeout.isZero() || streamTimeout.isNegative())
                ? DEFAULT_STREAM_TIMEOUT
                : streamTimeout;
    }

    /**
     * AI 创作主入口
     * @param aiChatRequest AI聊天请求参数
     * @return 流式返回的AI生成内容
     */
    public Flux<String> createContent(AiChatRequest aiChatRequest) {
        // 1. 获取人物卡信息
        List<CharacterCardsVo> characters = characterCardsService.getCharacterCardsByProjectId(aiChatRequest.getBookId());
        String characterInfo = buildCharacterInfo(characters);

        // 2. 构建系统提示词
        String systemPrompt = buildSystemPrompt(
                aiChatRequest.getTitle(),
                aiChatRequest.getWorldSetting(),
                characterInfo,
                aiChatRequest.getCreationType(),
                aiChatRequest.getStyle()
        );

        // 3. 调用 AI，改为流式返回。
        // 会话 id：有章节用章节、没有回落到书籍级——旧实现把 null 传给 advisor 参数会当场断言崩溃（BUG-09）。
        String conversationId = aiChatRequest.getChapterId() != null
                ? String.valueOf(aiChatRequest.getChapterId())
                : "book:" + aiChatRequest.getBookId();
        ChatClient.ChatClientRequestSpec spec = chatClient
                .prompt()
                .system(systemPrompt)
                .user(aiChatRequest.getUserInput())
                .advisors(advisorSpec -> advisorSpec.param(CONVERSATION_ID, conversationId));
        // RAG 挂载统一由 RagAdvisorFactory.enabled() 门面决定（开关 + embedding 已配置双条件），
        // 未配置时降级为纯聊天——与主流水线同一语义（本类不再自建 advisor）；
        // 空检索保真/注入边界模板由工厂的 augmentQuery 统一提供
        ragAdvisorFactory.forBook(aiChatRequest.getBookId())
                .ifPresent(advisor -> spec.advisors(advisor));
        return guardStream(spec.stream().content(), aiChatRequest.getBookId(), aiChatRequest.getChapterId())
                .timeout(streamTimeout);
    }

    /**
     * 为旧入口流式响应挂载中置安全门：每次订阅创建独立 StreamGuard，命中即断并落账 REJECT，
     * 正常收尾时通过 flush 补齐末尾滑动窗口字符。
     */
    private Flux<String> guardStream(Flux<String> rawStream, Long bookId, Long chapterId) {
        if (streamSafetyGate == null) {
            return rawStream;
        }
        return Flux.defer(() -> {
            StreamGuard guard = streamSafetyGate.newGuard();
            Flux<String> body = rawStream.handle((chunk, sink) -> {
                try {
                    guard.guarded(sink::next).accept(chunk);
                } catch (StreamSensitiveHitException hit) {
                    streamSafetyGate.recordReject(bookId, chapterId, hit.hits(), hit.partialText().length());
                    sink.error(hit);
                }
            });
            Flux<String> tail = Flux.create(sink -> {
                if (guard.tripped()) {
                    sink.complete();
                    return;
                }
                try {
                    guard.flush(sink::next);
                    sink.complete();
                } catch (StreamSensitiveHitException hit) {
                    streamSafetyGate.recordReject(bookId, chapterId, hit.hits(), hit.partialText().length());
                    sink.error(hit);
                }
            });
            return body.concatWith(tail);
        });
    }

    /**
     * 构建人物信息字符串
     * @param characters 项目中的所有角色卡
     * @return 格式化的人物信息
     */
    private String buildCharacterInfo(List<CharacterCardsVo> characters) {
        if (characters == null || characters.isEmpty()) {
            return "无角色设定信息。";
        }
        return characters.stream()
                .map(c -> String.format(
                        "角色名: %s\n描述: %s\n性格: %s\n外貌: %s\n背景: %s\n能力: %s\n弱点: %s\n目标: %s\n关系: %s\n---\n",
                        c.getName(),
                        c.getDescription(),
                        c.getPersonality(),
                        c.getAppearance(),
                        c.getBackground(),
                        c.getAbilities(),
                        c.getWeaknesses(),
                        c.getGoals(),
                        c.getRelationships() != null ? c.getRelationships().toString() : "无"
                ))
                .collect(Collectors.joining("\n"));
    }

    /**
     * 构建系统提示词
     * @param title 小说标题
     * @param worldSetting 世界观
     * @param characterInfo 角色信息
     * @param creationType 创作类型
     * @param style 风格要求
     * @return 完整的系统提示词
     */
    private String buildSystemPrompt(String title, String worldSetting, String characterInfo, String creationType, String style) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("你是一位专业的小说创作助手，正在协助创作小说《").append(title).append("》。\n\n");

        prompt.append("【世界观设定】\n").append(worldSetting).append("\n\n");

        prompt.append("【人物设定】\n").append(characterInfo).append("\n");

        if (style != null && !style.trim().isEmpty()) {
            prompt.append("【风格要求】\n请保持 ").append(style).append(" 的写作风格。\n\n");
        }

        // 与 Writer 共用同源任务文本（PromptLibrary，消除双份 switch 漂移）
        prompt.append("【任务】\n").append(PromptLibrary.taskInstruction(creationType));

        prompt.append("\n\n请开始创作：");

        return prompt.toString();
    }
}