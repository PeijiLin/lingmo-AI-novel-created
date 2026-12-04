package com.linpj.novel.create.rule;

import com.linpj.novel.create.pojo.entity.CharacterRelationships;
import com.linpj.novel.create.pojo.entity.NovelEventTimeline;
import com.linpj.novel.create.pojo.entity.NovelPlotThread;
import com.linpj.novel.create.pojo.entity.NovelWikiPage;
import com.linpj.novel.create.pojo.pipeline.AliveStatus;
import com.linpj.novel.create.pojo.vo.CharacterCardsVo;
import com.linpj.novel.create.service.CharacterStateService.LocationFact;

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
