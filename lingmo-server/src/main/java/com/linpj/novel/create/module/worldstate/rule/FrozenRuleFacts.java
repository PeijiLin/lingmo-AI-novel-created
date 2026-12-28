package com.linpj.novel.create.module.worldstate.rule;

import com.linpj.novel.create.module.book.pojo.CharacterRelationships;
import com.linpj.novel.create.module.worldstate.pojo.NovelEventTimeline;
import com.linpj.novel.create.module.worldstate.pojo.NovelPlotThread;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.pipeline.model.AliveStatus;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.worldstate.service.CharacterStateService.LocationFact;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 冻结规则事实记录类 */
public record FrozenRuleFacts(List<NovelWikiPage> characterPages, List<CharacterCardsVo> characters,
                              Map<Long, AliveStatus> alive, Map<Long, Set<String>> heldItems,
                              Map<Long, LocationFact> locations, List<CharacterRelationships> relationships,
                              List<NovelPlotThread> activeThreads, List<NovelPlotThread> secretThreads,
                              List<NovelEventTimeline> timeline, Map<Long, Integer> chapterNumbers,
                              Set<String> exempted, Set<String> protectedRules, Map<String, RuleStatus> statuses) {
    /** withoutUnverifiedChronology */
    public FrozenRuleFacts withoutUnverifiedChronology() {
        return new FrozenRuleFacts(characterPages, characters, Map.of(), Map.of(), Map.of(), List.of(), List.of(),
                List.of(), List.of(), Map.of(), exempted, protectedRules, statuses);
    }
}
