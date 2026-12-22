package com.linpj.novel.create.module.worldstate.rule;

import com.linpj.novel.create.module.book.entity.CharacterRelationships;
import com.linpj.novel.create.module.worldstate.entity.NovelEventTimeline;
import com.linpj.novel.create.module.worldstate.entity.NovelPlotThread;
import com.linpj.novel.create.module.kb.entity.NovelWikiPage;
import com.linpj.novel.create.module.creation.pipeline.model.AliveStatus;
import com.linpj.novel.create.module.book.vo.CharacterCardsVo;
import com.linpj.novel.create.module.worldstate.service.CharacterStateService.LocationFact;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record FrozenRuleFacts(List<NovelWikiPage> characterPages, List<CharacterCardsVo> characters,
                              Map<Long, AliveStatus> alive, Map<Long, Set<String>> heldItems,
                              Map<Long, LocationFact> locations, List<CharacterRelationships> relationships,
                              List<NovelPlotThread> activeThreads, List<NovelPlotThread> secretThreads,
                              List<NovelEventTimeline> timeline, Map<Long, Integer> chapterNumbers,
                              Set<String> exempted, Set<String> protectedRules, Map<String, RuleStatus> statuses) {
    public FrozenRuleFacts withoutUnverifiedChronology() {
        return new FrozenRuleFacts(characterPages, characters, Map.of(), Map.of(), Map.of(), List.of(), List.of(),
                List.of(), List.of(), Map.of(), exempted, protectedRules, statuses);
    }
}
