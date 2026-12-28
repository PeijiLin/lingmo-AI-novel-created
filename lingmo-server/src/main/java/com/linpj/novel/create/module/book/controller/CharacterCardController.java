package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.module.book.pojo.CharacterCardsAddRequest;
import com.linpj.novel.create.module.book.pojo.CharacterCards;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 角色卡片接口
 */
@RestController
@RequestMapping("/api/character-card")
public class CharacterCardController {

    /** 角色卡片服务 */
    private final CharacterCardsService characterCardService;
    /** 所有权 */
    private final BookOwnershipService ownership;

    public CharacterCardController(CharacterCardsService characterCardService, BookOwnershipService ownership) {
        this.characterCardService = characterCardService;
        this.ownership = ownership;
    }

    /** 按 id 取卡后以持久化的 bookId 校验归属，绝不信任请求里的 bookId。 */
    private CharacterCardsVo requireOwnedCard(Long id) {
        CharacterCardsVo card = characterCardService.getCharacterCardById(id);
        ownership.requireOwnedBook(card.getBookId());
        return card;
    }

    /**
     * 创建角色卡
     */
    @PostMapping("/add")
    public BaseResponse<CharacterCardsVo> createCharacterCard(
            @RequestBody CharacterCardsAddRequest characterCard) {
        ownership.requireOwnedBook(characterCard.getBookId());
        CharacterCardsVo savedCard = characterCardService.createCharacterCard(characterCard);
        return ResultUtils.success(savedCard);
    }

    /**
     * 更新角色卡
     */
    @PutMapping("/modify")
    public BaseResponse<CharacterCards> updateCharacterCard(@RequestBody CharacterCards characterCard) {
        CharacterCardsVo existing = requireOwnedCard(characterCard.getId());
        characterCard.setBookId(existing.getBookId());
        CharacterCards updatedCard = characterCardService.updateCharacterCard(characterCard);
        return ResultUtils.success(updatedCard);
    }

    /**
     * 删除角色卡
     */
    @DeleteMapping("/{id}")
    public BaseResponse<Boolean> deleteCharacterCard(@PathVariable Long id) {
        requireOwnedCard(id);
        characterCardService.deleteCharacterCard(id);
        return ResultUtils.success(true);
    }

    /**
     * 获取单个角色卡
     */
    @GetMapping("/{id}")
    public BaseResponse<CharacterCardsVo> getCharacterCard(@PathVariable Long id) {
        return ResultUtils.success(requireOwnedCard(id));
    }

    /**
     * 获取项目所有角色卡
     */
    @GetMapping("/project/{bookId}")
    public BaseResponse<List<CharacterCardsVo>> getCharacterCards(@PathVariable Long bookId) {
        ownership.requireOwnedBook(bookId);
        List<CharacterCardsVo> cards = characterCardService.getCharacterCardsByProjectId(bookId);
        return ResultUtils.success(cards);
    }

    /**
     * 根据角色名获取角色卡
     */
    @GetMapping("/project/{bookId}/name/{name}")
    public BaseResponse<CharacterCardsVo> getCharacterCardByName(
            @PathVariable Long bookId,
            @PathVariable String name) {
        ownership.requireOwnedBook(bookId);
        CharacterCardsVo card = characterCardService.getCharacterCardByName(bookId, name);
        return ResultUtils.success(card);
    }

    /**
     * 搜索角色卡（模糊匹配，前端传 keyword；兼容历史 name 命名）
     */
    @GetMapping("/project/{bookId}/search")
    public BaseResponse<List<CharacterCardsVo>> searchCharacterCards(
            @PathVariable Long bookId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "name", required = false) String name) {
        ownership.requireOwnedBook(bookId);
        String kw = org.apache.commons.lang3.StringUtils.isNotBlank(keyword) ? keyword : name;
        List<CharacterCardsVo> cards = characterCardService.searchCharacterCards(bookId, kw);
        return ResultUtils.success(cards);
    }
}