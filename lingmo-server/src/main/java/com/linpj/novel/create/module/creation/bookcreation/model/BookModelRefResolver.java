package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.user.service.UserModelConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 整书链路的模型引用解析：Kafka 消费线程没有登录态，按书籍作者反查用户，
 * 再以目标档位取该用户配置的快照。反查不到作者（孤儿书/存量异常数据）时回落
 * 平台引用，绝不让模型选择问题拖垮整书任务。
 *
 * <p>快照时机：整书 run 行无快照列（自定义 Mapper 的 NewRun/Run 记录成对），
 * 故在每个 Worker 执行时求快照——运行中途改配置对尚未执行的章节生效，
 * 已执行中的调用由网关按配置行版本缓存保持稳定（见 UserModelResolver）。
 */
@Component
public class BookModelRefResolver {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(BookModelRefResolver.class);

    /** 配置 */
    private final UserModelConfigService configs;
    /** 书籍 */
    private final BookInfoMapper books;
    /** 作者 */
    private final AuthorInfoMapper authors;

    public BookModelRefResolver(UserModelConfigService configs, BookInfoMapper books, AuthorInfoMapper authors) {
        this.configs = configs;
        this.books = books;
        this.authors = authors;
    }

    /** 按书解析：作者 → 该档位快照；无作者时平台引用。mode 为空按 STANDARD（整书候选默认拓扑）。 */
    public ModelRef resolveForBook(Long bookId, CreationMode mode) {
        CreationMode effective = mode == null ? CreationMode.STANDARD : mode;
        Long userId;
        try {
            userId = authorUserId(bookId);
        } catch (RuntimeException e) {
            // 查库故障不得让 Worker 重投死循环：回落平台（模型选择是可降级项，不是任务前置条件）
            log.warn("整书模型引用解析：作者查库失败，回落平台模型: bookId={}, mode={}, error={}",
                    bookId, effective, e.getMessage());
            return ModelRef.platform(null, effective);
        }
        if (userId == null) {
            if (bookId != null) {
                log.warn("整书模型引用解析：书籍作者反查失败，回落平台模型: bookId={}, mode={}", bookId, effective);
            }
            return ModelRef.platform(null, effective);
        }
        return configs.snapshot(userId, effective);
    }

    /** 书籍作者用户ID（链：book_info.author_id → author_info.user_id）；任一环节缺失返回 null。 */
    public Long authorUserId(Long bookId) {
        if (bookId == null) {
            return null;
        }
        var book = books.selectById(bookId);
        if (book == null || book.getAuthorId() == null) {
            return null;
        }
        var author = authors.selectById(book.getAuthorId());
        return author == null ? null : author.getUserId();
    }
}
