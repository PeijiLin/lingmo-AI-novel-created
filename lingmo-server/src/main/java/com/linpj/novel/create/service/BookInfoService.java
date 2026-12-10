package com.linpj.novel.create.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.pojo.dto.BookCreateRequest;
import com.linpj.novel.create.pojo.dto.BookInfoUpdateRequest;
import com.linpj.novel.create.pojo.dto.BookPageRequest;
import com.linpj.novel.create.pojo.dto.BookPublishRequest;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.vo.BookInfoListVo;

import java.util.Collection;
import java.util.List;

/**
* @author HL
* @description 针对表【book_info(小说信息)】的数据库操作Service
* @createDate 2025-09-09 16:27:08
*/
public interface BookInfoService extends IService<BookInfo> {

    Page<BookInfoListVo> pageBookList(BookPageRequest bookPageRequest);

    List<BookInfoListVo> queryBookListByAuthorId(Long userId);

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
     * 兼容旧调用，发布该书所有非空草稿。
     */
    void publishBook(Long bookId);

    void publishBook(BookPublishRequest request);

    /**
     * 阅读量 +1（阅读器打开章节时上报）
     * @param bookId 作品 id
     */
    void incrementReadingCount(Long bookId);

    /** 带已解析用户 ID 的计数（公开读端点拦截器不填充上下文时由控制器从 Bearer 解析后传入） */
    void incrementReadingCount(Long bookId, Long userId);

    /**
     * 轻量榜单：按阅读量倒序
     * @param limit 返回条数
     */
    List<BookInfoListVo> queryRanking(int limit);

    /**
     * 按 id 批量取书籍 VO（供书架等关联查询复用转换逻辑）
     */
    List<BookInfoListVo> listVoByIds(Collection<Long> ids);
}
