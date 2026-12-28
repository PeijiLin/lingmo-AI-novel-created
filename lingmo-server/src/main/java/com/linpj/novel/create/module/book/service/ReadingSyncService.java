package com.linpj.novel.create.module.book.service;

import com.linpj.novel.create.module.book.pojo.AnnotationUpsertRequest;
import com.linpj.novel.create.module.book.pojo.ReadProgressPutRequest;
import com.linpj.novel.create.module.book.pojo.AnnotationVo;
import com.linpj.novel.create.module.book.pojo.MyProgressVo;
import com.linpj.novel.create.module.book.pojo.ReadProgressVo;

import java.util.List;

/**
 * 阅读进度/批注上云（C4）：进度按用户+书一行 upsert（finished 只进不退），
 * 批注按 (userId, clientId) 幂等 upsert；所有操作只碰调用者自己的行。
 *
 * @author HL
 */
public interface ReadingSyncService {

    /** 获取进度 */
    ReadProgressVo getProgress(Long userId, Long bookId);

    /** 本人全部云端进度（按更新时间倒序，已删书籍跳过），供「继续阅读」合并列表。 */
    List<MyProgressVo> listMyProgress(Long userId);

    /** 保存进度 */
    void saveProgress(Long userId, Long bookId, ReadProgressPutRequest request);

    /** 列出注解 */
    List<AnnotationVo> listAnnotations(Long userId, Long bookId);

    /** 插入或更新注解 */
    void upsertAnnotation(Long userId, Long bookId, AnnotationUpsertRequest request);

    /** 删除注解 */
    void deleteAnnotation(Long userId, Long bookId, String clientId);
}
