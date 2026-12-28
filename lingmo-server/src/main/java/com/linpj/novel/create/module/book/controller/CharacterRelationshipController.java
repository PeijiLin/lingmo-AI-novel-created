package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.pojo.CharacterRelationships;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色关系边接口（P0：关系进黑板的编辑入口）
 *
 * <p>路径与角色卡保持一致：控制器自带 /api 前缀，最终浏览器路径为 /api/api/character-relationship/*。
 *
 * @author HL
 */
@RestController
@RequestMapping("/api/character-relationship")
public class CharacterRelationshipController {

    /** 关系服务 */
    private final CharacterRelationshipsService relationshipsService;
    /** 角色卡片服务 */
    private final CharacterCardsService characterCardsService;
    /** 所有权 */
    private final BookOwnershipService ownership;

    public CharacterRelationshipController(CharacterRelationshipsService relationshipsService,
                                           CharacterCardsService characterCardsService,
                                           BookOwnershipService ownership) {
        this.relationshipsService = relationshipsService;
        this.characterCardsService = characterCardsService;
        this.ownership = ownership;
    }

    /** 本书全部关系边（含历史生效区间） */
    @GetMapping("/list/{bookId}")
    public BaseResponse<List<CharacterRelationships>> list(@PathVariable Long bookId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的书籍ID");
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(relationshipsService.listForBook(bookId));
    }

    /** 当前章生效的关系边（chapterNum 可空：只返回长期有效边） */
    @GetMapping("/active/{bookId}")
    public BaseResponse<List<CharacterRelationships>> active(@PathVariable Long bookId,
                                                            @RequestParam(required = false) Integer chapterNum) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的书籍ID");
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(relationshipsService.listActive(bookId, chapterNum));
    }

    /** 添加 */
    @PostMapping("/add")
    public BaseResponse<Long> add(@RequestBody CharacterRelationships edge) {
        validate(edge);
        ownership.requireOwnedBook(edge.getBookId());
        requireCharacterInBook(edge.getFromCharacterId(), edge.getBookId());
        requireCharacterInBook(edge.getToCharacterId(), edge.getBookId());
        edge.setId(null);
        boolean saved = relationshipsService.save(edge);
        ThrowsUtils.throwIf(!saved, ErrorCode.SYSTEM_ERROR);
        if (edge.getId() == null) {
            // 部分部署下 AUTO 主键未回填到实体，按业务键回查最新行补齐返回 id
            CharacterRelationships persisted = relationshipsService.getOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<CharacterRelationships>()
                            .eq(CharacterRelationships::getBookId, edge.getBookId())
                            .eq(CharacterRelationships::getFromCharacterId, edge.getFromCharacterId())
                            .eq(CharacterRelationships::getToCharacterId, edge.getToCharacterId())
                            .orderByDesc(CharacterRelationships::getId)
                            .last("LIMIT 1"));
            if (persisted != null) {
                edge.setId(persisted.getId());
            }
        }
        return ResultUtils.success(edge.getId());
    }

    /** modify */
    @PutMapping("/modify")
    public BaseResponse<Boolean> modify(@RequestBody CharacterRelationships edge) {
        ThrowsUtils.throwIf(edge == null || edge.getId() == null || edge.getId() <= 0,
                ErrorCode.PARAMS_ERROR, "无效的关系ID");
        validate(edge);
        CharacterRelationships existing = relationshipsService.getById(edge.getId());
        ThrowsUtils.throwIf(existing == null, ErrorCode.NOT_FOUND_ERROR, "关系记录不存在");
        ownership.requireOwnedBook(existing.getBookId());
        ThrowsUtils.throwIf(!existing.getBookId().equals(edge.getBookId()),
                ErrorCode.PARAMS_ERROR, "关系所属作品不匹配");
        requireCharacterInBook(edge.getFromCharacterId(), edge.getBookId());
        requireCharacterInBook(edge.getToCharacterId(), edge.getBookId());
        return ResultUtils.success(relationshipsService.updateById(edge));
    }

    /** 删除 */
    @DeleteMapping("/{id}")
    public BaseResponse<Boolean> delete(@PathVariable Long id) {
        ThrowsUtils.throwIf(id == null || id <= 0, ErrorCode.PARAMS_ERROR, "无效的关系ID");
        CharacterRelationships existing = relationshipsService.getById(id);
        ThrowsUtils.throwIf(existing == null, ErrorCode.NOT_FOUND_ERROR, "关系记录不存在");
        ownership.requireOwnedBook(existing.getBookId());
        return ResultUtils.success(relationshipsService.removeById(id));
    }

    /** 校验 */
    private static void validate(CharacterRelationships edge) {
        ThrowsUtils.throwIf(edge == null, ErrorCode.PARAMS_ERROR);
        ThrowsUtils.throwIf(edge.getBookId() == null || edge.getBookId() <= 0, ErrorCode.PARAMS_ERROR, "书籍ID不能为空");
        ThrowsUtils.throwIf(edge.getFromCharacterId() == null, ErrorCode.PARAMS_ERROR, "起始角色不能为空");
        ThrowsUtils.throwIf(edge.getToCharacterId() == null, ErrorCode.PARAMS_ERROR, "目标角色不能为空");
        ThrowsUtils.throwIf(edge.getFromCharacterId().equals(edge.getToCharacterId()),
                ErrorCode.PARAMS_ERROR, "起始角色与目标角色不能相同");
        ThrowsUtils.throwIf(edge.getIntensity() != null && (edge.getIntensity() < 0 || edge.getIntensity() > 9),
                ErrorCode.PARAMS_ERROR, "关系强度须为 0-9");
    }

    /** 确保角色书籍 */
    private void requireCharacterInBook(Long characterId, Long bookId) {
        CharacterCardsVo card = characterCardsService.getCharacterCardById(characterId);
        ThrowsUtils.throwIf(card == null || !bookId.equals(card.getBookId()),
                ErrorCode.PARAMS_ERROR, "角色不存在或不属于该作品");
    }
}
