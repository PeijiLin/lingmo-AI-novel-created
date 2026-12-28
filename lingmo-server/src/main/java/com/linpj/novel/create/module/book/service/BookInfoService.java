package com.linpj.novel.create.module.book.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.module.book.pojo.BookCreateRequest;
import com.linpj.novel.create.module.book.pojo.BookInfoUpdateRequest;
import com.linpj.novel.create.module.book.pojo.BookPageRequest;
import com.linpj.novel.create.module.book.pojo.BookPublishRequest;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;

import org.springframework.web.multipart.MultipartFile;

import java.util.Collection;
import java.util.List;

/**
* @author HL
* @description 针对表【book_info(小说信息)】的数据库操作Service
* @createDate 2025-09-09 16:27:08
*/
public interface BookInfoService extends IService<BookInfo> {

    /** 页面书籍列出 */
    Page<BookInfoListVo> pageBookList(BookPageRequest bookPageRequest);

    /** 按作者ID查询书籍列出 */
    List<BookInfoListVo> queryBookListByAuthorId(Long userId);

    /** 按ID查询书籍信息 */
    BookInfoListVo queryBookInfoById(Long bookId);

    /**
     * 新建作品（book_info 落库）
     * @param request 书名/简介/方向；authorId 缺省时从当前登录用户自动关联/创建作者
     * @return 新作品 VO
     */
    BookInfoListVo createBook(BookCreateRequest request);

    /**
     * 更新作品信息（A2：书籍编辑）。
     * 归属校验由控制器完成（ownership.requireOwnedBook），本方法只负责落库与缓存清理。
     * @param request bookId + 可编辑字段
     * @return 更新后的 VO
     */
    BookInfoListVo updateBookInfo(BookInfoUpdateRequest request);

    /**
     * 删除作品（A3：软删除）。
     * 归属校验由控制器完成；仅标记 is_deleted=1，章节/知识库/账本等关联数据保留。
     * @param bookId 作品 id
     */
    void deleteBook(Long bookId);

    /**
     * 上传/替换封面（B1）：校验格式（jpg/png/webp）与大小（≤2MB）后落存储并回写 picUrl，
     * 替换成功后清理旧对象；落库失败时清理刚上传的新对象。归属校验由控制器完成。
     *
     * @param bookId 作品 id
     * @param file   封面图片（表单字段 file）
     * @return 新封面 URL
     */
    String uploadBookCover(Long bookId, MultipartFile file);

    /**
     * 全书导出（B4）：按章号升序流式拼装书头与章节正文写入 out。
     * format：txt/md（缺省 txt）；source：published（发布章节）/draft（章节草稿，未发布章标「草稿」）。
     * 归属校验由控制器完成。
     */
    void exportBook(Long bookId, String format, String source, java.io.OutputStream out);

    /**
     * 兼容旧调用，发布该书所有非空草稿。
     */
    void publishBook(Long bookId);

    /** 发布书籍 */
    void publishBook(BookPublishRequest request);

    /**
     * 阅读量 +1（阅读器打开章节时上报）
     * @param bookId 作品 id
     */
    void incrementReadingCount(Long bookId);

    /** 带已解析用户 ID 的计数（公开读端点拦截器不填充上下文时由控制器从 Bearer 解析后传入） */
    void incrementReadingCount(Long bookId, Long userId);

    /** 带客户端 IP 的计数：无登录态时按 IP+书去重（公开端点可匿名刷榜，须挡） */
    void incrementReadingCount(Long bookId, Long userId, String clientIp);

    /**
     * 轻量榜单：按阅读量倒序
     * @param limit 返回条数
     */
    List<BookInfoListVo> queryRanking(int limit);

    /**
     * 分榜（T9）：period=TOTAL 累计阅读 / DAY 今日 / WEEK 近7天（按日统计求和），
     * categoryId 非空时仅该分类；0 阅读与测试书不入榜。非法 period 归一 TOTAL。
     */
    List<BookInfoListVo> queryRanking(int limit, String period, Long categoryId);

    /**
     * 书名/作者模糊搜索（C1）：关键词空白返回空页不查库；通配符转义后匹配，
     * 连载与完结均纳入（发现页的连载过滤不套用到搜索）。
     */
    Page<BookInfoListVo> searchBooks(String keyword, long pageNum, long pageSize);

    /** 带排序的书目搜索（T8）：sort 取 LATEST/HOTTEST/WORD_COUNT，非法值归一 LATEST。 */
    Page<BookInfoListVo> searchBooks(String keyword, long pageNum, long pageSize, String sort);

    /**
     * 作者公开资料（C3）：笔名/方向 + 已发布作品（有可读章节的作品，无章节草稿不出现）。
     * 作者档案不存在返回 40400。
     */
    com.linpj.novel.create.module.user.pojo.AuthorPublicVo getAuthorPublicProfile(Long authorId);

    /**
     * 按 id 批量取书籍 VO（供书架等关联查询复用转换逻辑）
     */
    List<BookInfoListVo> listVoByIds(Collection<Long> ids);
}
