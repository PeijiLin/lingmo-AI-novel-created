package com.linpj.novel.create.module.kb.wiki;

import com.linpj.novel.create.module.kb.entity.NovelWikiAnchor;
import com.linpj.novel.create.module.kb.entity.NovelWikiPage;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Wiki 正典页服务（M3：CRUD / 版本 / 别名 / 状态）
 *
 * @author HL
 */
public interface WikiPageService {

    /** 新建页（同书同 entity_type+entity_key 幂等：已存在则返回已有页） */
    NovelWikiPage upsertPage(NovelWikiPage page, List<String> aliases);

    /** 手动新建非角色设定页；entityKey 缺省由类型 + 归一化名生成 */
    NovelWikiPage createPage(Long bookId, String entityType, String entityKey, String title,
                             String canonical, Object attrs, List<String> aliases);

    /** 编辑页卡：canonical/attrs/title 变更走版本 +1；状态流转单独方法 */
    NovelWikiPage editPage(Long pageId, String title, String canonical, Object attrs);

    /** 状态流转：DRAFT→CANON / CANON→DEPRECATED（DEPRECATED 不可复活——改设新页） */
    NovelWikiPage changeStatus(Long pageId, String targetStatus);

    /** 别名全量覆盖（事务内 delete + insert）；返回 applied 与冲突 skipped（含占用页 id） */
    Map<String, Object> replaceAliases(Long pageId, List<String> aliases);

    /** 按页取别名 */
    List<String> aliasesOf(Long pageId);

    /** 批量按页取别名（一次 IN 查询；无别名的页在结果中缺省，调用方按空处理） */
    Map<Long, List<String>> aliasesByPageIds(Collection<Long> pageIds);

    /** 按页取依据锚点（M4：wiki.get 工具与引文回指的数据源） */
    List<NovelWikiAnchor> anchorsOf(Long pageId);

    /** 同页 + 同来源 + 同字段只保留一条依据锚点（幂等） */
    NovelWikiAnchor appendAnchorIfAbsent(NovelWikiAnchor anchor);

    /** 按页 ID 取页（不存在抛 404 业务异常） */
    NovelWikiPage getPage(Long pageId);

    /** 别名定位（归一化后精确匹配；命中返回页，未命中返回 null；废弃页不参与定位） */
    NovelWikiPage locateByAlias(Long bookId, String name);

    /** 本书全部正典页（status = CANON，供页卡注入与图谱默认视图） */
    List<NovelWikiPage> listCanonPages(Long bookId);

    /** 按实体类型过滤的正典页 */
    List<NovelWikiPage> listCanonPages(Long bookId, String entityType);

    /** 列表筛选：status = CANON / DRAFT / DEPRECATED / ALL；entityType 可空 */
    List<NovelWikiPage> listPages(Long bookId, String entityType, String status);

    /** 页卡渲染（provenance 标记 [wiki:{id}]，供 Critic/引文回指；硬 attrs 永不截断） */
    String renderPages(Long bookId, List<Long> pageIds);

    /** 删除页（级联清别名/锚点；调用方自决是否清 SETTING chunk） */
    void deletePage(Long pageId);
}
