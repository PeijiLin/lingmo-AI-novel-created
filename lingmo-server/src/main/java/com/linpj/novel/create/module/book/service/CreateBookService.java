package com.linpj.novel.create.module.book.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.module.book.pojo.CreateBookAddRequest;
import com.linpj.novel.create.module.book.pojo.CreateBookPageRequest;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.module.book.pojo.CreateBookVo;

/**
* @author HL
* @description 针对表【create_book】的数据库操作Service
* @createDate 2025-09-14 16:43:21
*/
public interface CreateBookService extends IService<CreateBook> {

    /** 按书籍ID创建书籍页面 */
    Page<CreateBookVo> createBookPageByBookId(CreateBookPageRequest createBookPageRequest);

    /**
     * 添加章节
     * @param createBookAddRequest
     * @return
     */
    CreateBookVo addCreateBook(CreateBookAddRequest createBookAddRequest);

    /** 更新创建书籍 */
    void updateCreateBook(CreateBook createBook);

    /**
     * 删除章节草稿（A4：仅未发布草稿可删；已发布草稿禁删，先撤回发布再删）。
     * 删章不重排其余章节章号——章号是发布侧 book_chapter 与 RAG 分块的身份键，重排会撞坏既有绑定。
     *
     * @param chapter 控制器已完成归属校验的章节实体
     */
    void deleteChapter(CreateBook chapter);

    /**
     * 按提交顺序重排全书章节（A4）：chapterIds 必须恰好覆盖该书全部章节草稿。
     * 已发布章节章号固定不动；未发布章节用剩余空闲章号按提交相对顺序落位，无法跨越已发布章节拖动。
     *
     * @return 按新章号升序的章节列表
     */
    java.util.List<CreateBookVo> reorderChapters(Long bookId, java.util.List<Long> chapterIds);
}
