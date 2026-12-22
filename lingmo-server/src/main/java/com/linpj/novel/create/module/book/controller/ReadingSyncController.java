package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.pojo.AnnotationUpsertRequest;
import com.linpj.novel.create.module.book.pojo.ReadProgressPutRequest;
import com.linpj.novel.create.module.book.pojo.AnnotationVo;
import com.linpj.novel.create.module.book.pojo.ReadProgressVo;
import com.linpj.novel.create.module.book.service.ReadingSyncService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 阅读进度/批注上云（C4）：全部只认登录态，进度与批注均只碰调用者自己的行。
 *
 * @author HL
 */
@RestController
@RequestMapping("/book/{bookId}")
public class ReadingSyncController {

    private final ReadingSyncService readingSyncService;

    public ReadingSyncController(ReadingSyncService readingSyncService) {
        this.readingSyncService = readingSyncService;
    }

    private Long requireCurrentUserId() {
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        return userId;
    }

    private void requireValidBookId(Long bookId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
    }

    @GetMapping("/progress")
    public BaseResponse<ReadProgressVo> getProgress(@PathVariable("bookId") Long bookId) {
        requireValidBookId(bookId);
        return ResultUtils.success(readingSyncService.getProgress(requireCurrentUserId(), bookId));
    }

    @PutMapping("/progress")
    public BaseResponse<?> saveProgress(@PathVariable("bookId") Long bookId,
                                        @RequestBody ReadProgressPutRequest request) {
        requireValidBookId(bookId);
        readingSyncService.saveProgress(requireCurrentUserId(), bookId, request);
        return ResultUtils.success(null, "进度已保存");
    }

    @GetMapping("/annotations")
    public BaseResponse<List<AnnotationVo>> listAnnotations(@PathVariable("bookId") Long bookId) {
        requireValidBookId(bookId);
        return ResultUtils.success(readingSyncService.listAnnotations(requireCurrentUserId(), bookId));
    }

    @PostMapping("/annotations")
    public BaseResponse<?> upsertAnnotation(@PathVariable("bookId") Long bookId,
                                            @Valid @RequestBody AnnotationUpsertRequest request) {
        requireValidBookId(bookId);
        readingSyncService.upsertAnnotation(requireCurrentUserId(), bookId, request);
        return ResultUtils.success(null, "批注已同步");
    }

    @DeleteMapping("/annotations/{clientId}")
    public BaseResponse<?> deleteAnnotation(@PathVariable("bookId") Long bookId,
                                            @PathVariable("clientId") String clientId) {
        requireValidBookId(bookId);
        readingSyncService.deleteAnnotation(requireCurrentUserId(), bookId, clientId);
        return ResultUtils.success(null, "批注已删除");
    }
}
