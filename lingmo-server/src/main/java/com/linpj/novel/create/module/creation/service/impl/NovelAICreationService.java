package com.linpj.novel.create.module.creation.service.impl;

import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.springframework.ai.chat.memory.ChatMemory.CONVERSATION_ID;

/**
 * @author HL
 */
@Service
public class NovelAICreationService {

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


    public NovelAICreationService(ChatClient chatClient, CharacterCardsService characterCardsService,
                                  CreateBookService createBookService, BookInfoService bookInfoService,
                                  RagAdvisorFactory ragAdvisorFactory) { // 注入服务
        this.characterCardsService = characterCardsService;
        // 构建 ChatClient，整合 RAG 和对话记忆
        this.chatClient = chatClient;
        this.createBookService = createBookService;
        this.bookInfoService = bookInfoService;
        this.ragAdvisorFactory = ragAdvisorFactory;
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
        return spec.stream().content();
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