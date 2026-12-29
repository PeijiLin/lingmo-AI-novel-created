package com.linpj.novel.create.module.kb.wiki.impl;

import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.wiki.WikiBootstrapService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.common.utils.AiKeyProbe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Wiki 初始化实现（M3）
 *
 * <p>角色卡 → CHARACTER 页：canonical 由卡面字段拼装，attrs 提取白名单键（gender/age/occupation）。
 * 世界观 → WORLD_RULE 页：entity_key=rule:world_setting（每书一条），canonical=全文。
 * 页卡同步生成 SETTING 块（含 page_id），供检索路由"锚点下钻"主路径。
 *
 * @author HL
 */
@Service
public class WikiBootstrapServiceImpl implements WikiBootstrapService {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(WikiBootstrapServiceImpl.class);

    /** Wiki页面服务 */
    private final WikiPageService wikiPageService;
    /** 角色卡片服务 */
    private final CharacterCardsService characterCardsService;
    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;
    /** 嵌入向量索引服务 */
    private final EmbeddingIndexService embeddingIndexService;
    /** 短事务模板：仅包裹页卡落库，确保向量化在事务外执行 */
    private final TransactionTemplate txTemplate;

    /** 仅判断 embedding 是否可用（AiKeyProbe 同口径），永不回显 */
    @Value("${spring.ai.openai.embedding.api-key:}")
    private String embeddingApiKey;

    public WikiBootstrapServiceImpl(WikiPageService wikiPageService,
                                    CharacterCardsService characterCardsService,
                                    BookInfoService bookInfoService,
                                    EmbeddingIndexService embeddingIndexService) {
        this(wikiPageService, characterCardsService, bookInfoService, embeddingIndexService, null);
    }

    @Autowired
    public WikiBootstrapServiceImpl(WikiPageService wikiPageService,
                                    CharacterCardsService characterCardsService,
                                    BookInfoService bookInfoService,
                                    EmbeddingIndexService embeddingIndexService,
                                    ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this.wikiPageService = wikiPageService;
        this.characterCardsService = characterCardsService;
        this.bookInfoService = bookInfoService;
        this.embeddingIndexService = embeddingIndexService;
        PlatformTransactionManager txManager = txManagerProvider == null ? null : txManagerProvider.getIfAvailable();
        this.txTemplate = txManager == null ? null : new TransactionTemplate(txManager);
    }

    @Override
    public BootstrapResult bootstrap(Long bookId) {
        if (bookId == null || bookId <= 0) {
            return new BootstrapResult(0, 0, 0);
        }
        // 页卡写入先在短事务内提交，再于事务外重建 SETTING 向量，避免 Embedding HTTP 占用数据库连接
        CreatedCounts created = inTransaction(() -> new CreatedCounts(
                bootstrapCharacterPages(bookId),
                bootstrapWorldSettingPage(bookId)));
        int characterCreated = created.character();
        int worldRuleCreated = created.worldRule();
        // embedding 未配置时只建页、跳过分块（如实返回 0）：页面对 Wiki/图谱浏览仍有价值，
        // 不因检索不可用整单失败、也不留下"已创建却报失败"的部分状态（BUG-12）。
        boolean embeddingConfigured = AiKeyProbe.isConfigured(embeddingApiKey);
        int settingChunks = embeddingConfigured ? rebuildSettingChunks(bookId) : 0;
        if (!embeddingConfigured) {
            log.warn("Embedding 未配置，跳过 SETTING 分块重建: bookId={}", bookId);
        }
        // 返回的是「有效页总数」而非「本次新建数」：重复初始化时 Embedding 不可用
        // 不得被误判为「没有可初始化的设定」（页面已存在只是本次没有新建）。
        List<NovelWikiPage> canonPages = wikiPageService.listCanonPages(bookId);
        int characterPages = (int) canonPages.stream()
                .filter(p -> "CHARACTER".equals(p.getEntityType())).count();
        int worldRulePages = (int) canonPages.stream()
                .filter(p -> "WORLD_RULE".equals(p.getEntityType())).count();
        log.info("Wiki 初始化: bookId={}, 新建角色页={}, 新建世界观页={}, 有效页 char={}, world={}, settingChunks={}",
                bookId, characterCreated, worldRuleCreated, characterPages, worldRulePages, settingChunks);
        return new BootstrapResult(characterPages, worldRulePages, settingChunks);
    }

    // ------------------------------------------------------------------
    // 角色卡 → CHARACTER 页
    // ------------------------------------------------------------------

    /** 启动初始化角色页面 */
    private int bootstrapCharacterPages(Long bookId) {
        List<CharacterCardsVo> cards;
        try {
            cards = characterCardsService.getCharacterCardsByProjectId(bookId);
        } catch (Exception e) {
            return 0; // 角色卡通道故障：跳过初始化，不阻塞
        }
        if (cards == null || cards.isEmpty()) {
            return 0;
        }
        int created = 0;
        for (CharacterCardsVo card : cards) {
            if (card == null || card.getId() == null || card.getName() == null) {
                continue;
            }
            NovelWikiPage page = new NovelWikiPage();
            page.setBookId(bookId);
            page.setEntityType("CHARACTER");
            page.setEntityId(card.getId());
            page.setEntityKey("char:" + card.getId());
            page.setTitle(card.getName());
            page.setCanonical(renderCharacterCanonical(card));
            page.setAttrs(whitelistAttrs(card));
            NovelWikiPage saved = wikiPageService.upsertPage(page, List.of(card.getName()));
            if (saved.getVersion() != null && saved.getVersion() == 1
                    && saved.getUpdatedAt() != null && saved.getCreatedAt() != null
                    && saved.getCreatedAt().equals(saved.getUpdatedAt())) {
                created++; // 本次新建（幂等区分：已存在页 version>1 或时间不同）
            }
        }
        return created;
    }

    /** 渲染角色Canonical */
    private static String renderCharacterCanonical(CharacterCardsVo card) {
        StringBuilder sb = new StringBuilder();
        appendIfPresent(sb, "描述", card.getDescription());
        appendIfPresent(sb, "性格", card.getPersonality());
        appendIfPresent(sb, "外貌", card.getAppearance());
        appendIfPresent(sb, "背景", card.getBackground());
        appendIfPresent(sb, "能力", card.getAbilities());
        appendIfPresent(sb, "弱点", card.getWeaknesses());
        appendIfPresent(sb, "目标", card.getGoals());
        return sb.isEmpty() ? null : sb.toString();
    }

    /** 白名单 attrs（§3.4 首版只收确定性字段；自由文本留在 canonical） */
    private static Map<String, Object> whitelistAttrs(CharacterCardsVo card) {
        Map<String, Object> attrs = new LinkedHashMap<>();
        if (card.getGender() != null && !card.getGender().isBlank()) {
            attrs.put("gender", card.getGender());
        }
        if (card.getAge() != null) {
            attrs.put("age", card.getAge());
        }
        if (card.getOccupation() != null && !card.getOccupation().isBlank()) {
            attrs.put("occupation", card.getOccupation());
        }
        return attrs.isEmpty() ? null : attrs;
    }

    /** 追加Present */
    private static void appendIfPresent(StringBuilder sb, String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append('\n');
        }
        sb.append(label).append("：").append(value.strip());
    }

    // ------------------------------------------------------------------
    // 世界观 → WORLD_RULE 页
    // ------------------------------------------------------------------

    /** 启动初始化世界设置页面 */
    private int bootstrapWorldSettingPage(Long bookId) {
        BookInfo book;
        try {
            book = bookInfoService.getById(bookId);
        } catch (Exception e) {
            return 0;
        }
        if (book == null) {
            return 0;
        }
        // world_setting 目前没有写入入口：建书时填的是 book_desc，需回退，否则正典初始化永远空转
        String worldSetting = book.getWorldSetting();
        if (worldSetting == null || worldSetting.isBlank()) {
            worldSetting = book.getBookDesc();
        }
        if (worldSetting == null || worldSetting.isBlank()) {
            return 0;
        }
        NovelWikiPage page = new NovelWikiPage();
        page.setBookId(bookId);
        page.setEntityType("WORLD_RULE");
        page.setEntityKey("rule:world_setting");
        page.setTitle("世界观总纲");
        page.setCanonical(worldSetting);
        NovelWikiPage saved = wikiPageService.upsertPage(page, List.of("世界观", "世界设定"));
        boolean isNew = saved.getVersion() != null && saved.getVersion() == 1
                && saved.getCreatedAt() != null && saved.getCreatedAt().equals(saved.getUpdatedAt());
        return isNew ? 1 : 0;
    }

    // ------------------------------------------------------------------
    // SETTING 块重建（页卡 → 检索主路径数据源）
    // ------------------------------------------------------------------

    /** 把有效页的 canonical 重新切块入向量（page_id 打标；先清旧 SETTING 块） */
    private int rebuildSettingChunks(Long bookId) {
        List<NovelWikiPage> pages = wikiPageService.listCanonPages(bookId);
        if (pages.isEmpty()) {
            return 0;
        }
        embeddingIndexService.deleteSettingChunks(bookId);
        int total = 0;
        for (NovelWikiPage page : pages) {
            if (page.getCanonical() == null || page.getCanonical().isBlank()) {
                continue;
            }
            total += embeddingIndexService.indexSettingContent(bookId, page.getId(), page.getCanonical());
        }
        return total;
    }

    private <T> T inTransaction(Supplier<T> action) {
        if (txTemplate == null) {
            return action.get();
        }
        return txTemplate.execute(status -> action.get());
    }

    private record CreatedCounts(int character, int worldRule) {
    }
}
