package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.worldstate.service.StoryDigestService;
import com.linpj.novel.create.module.worldstate.service.EventTimelineService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

public class ChapterSettlementCoreTest {

    private final BookSettlementMapper storage = mock(BookSettlementMapper.class);
    private final StoryDigestService digests = mock(StoryDigestService.class);
    private final EventTimelineService events = mock(EventTimelineService.class);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final ChapterSettlementCore core = new ChapterSettlementCore(storage, digests, events, wakeup);

    private static final String EXTRACTION = """
            {"schemaVersion":1,"storyTime":"第三天夜里","summary":"温言在渡口与旧友重逢，得知封港另有隐情。",
             "facts":[{"kind":"EVENT","subject":"温言","detail":"在渡口与旧友重逢",
                       "evidence":{"paragraph":1,"start":0,"end":8,"quote":"在渡口与旧友重逢"}},
                      {"kind":"LOCATION","subject":"雾港渡口","detail":"浓雾锁江",
                       "evidence":{"paragraph":1,"start":10,"end":14,"quote":"浓雾锁江"}}]}
            """;

    @Test
    void 按已入库抽取结果提交摘要与事件并推进水位() {
        when(storage.lock(55L)).thenReturn(settlement("PENDING", null, EXTRACTION));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(storage.hasPendingPredecessor(8L, 7)).thenReturn(false);
        when(storage.settledRevision(51L, 55L)).thenReturn(null);
        when(storage.markCoreDone(55L)).thenReturn(1);
        when(digests.getDigest(8L)).thenReturn("第6章 旧信：上一章摘要");
        when(storage.waitingRuns(8L)).thenReturn(List.of(new BookSettlementMapper.WaitingRun(31L, 4L)));

        var outcome = core.settle(55);

        assertEquals(ChapterSettlementCore.Outcome.DONE, outcome);
        verify(storage).initState(8L);
        verify(storage).lockState(8L);
        verify(wakeup).afterSettlement(31L, 4L);
        verify(digests).saveDigest(eq(8L), eq(51L), eq("第6章 旧信：上一章摘要\n第7章 雾港：温言在渡口与旧友重逢，得知封港另有隐情。"));
        // Offset 为 worldstate 包私有类型：此处使用全裸值校验（与被测实现入参一致）
        verify(events).recordEvent(8L, 51L, null, "NORMAL", null,
                "第三天夜里", 51L, "温言：在渡口与旧友重逢", null, List.of(), null);
        verify(storage).markCoreDone(55L);
        verify(storage).advanceWatermark(8L, 7);
        verify(storage, never()).markCoreFailed(anyLong(), any());
    }

    @Test
    void 存在未完成前序章时阻塞且不写账() {
        when(storage.lock(55L)).thenReturn(settlement("PENDING", null, EXTRACTION));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(storage.hasPendingPredecessor(8L, 7)).thenReturn(true);

        assertEquals(ChapterSettlementCore.Outcome.BLOCKED, core.settle(55));

        verifyNoInteractions(digests, events);
        verify(storage, never()).markCoreDone(anyLong());
        verify(storage, never()).advanceWatermark(anyLong(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void 同章存在更新版本时整行作废() {
        when(storage.lock(55L)).thenReturn(settlement("PENDING", null, EXTRACTION));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(true);

        assertEquals(ChapterSettlementCore.Outcome.SUPERSEDED, core.settle(55));

        verify(storage).supersedeStages(55L);
        verifyNoInteractions(digests, events);
    }

    @Test
    void 抽取结果缺失时核心终态失败() {
        when(storage.lock(55L)).thenReturn(settlement("PENDING", null, null));

        assertEquals(ChapterSettlementCore.Outcome.FAILED, core.settle(55));

        verify(storage).markCoreFailed(eq(55L), org.mockito.ArgumentMatchers.contains("抽取"));
        verifyNoInteractions(digests, events);
        verify(storage, never()).markCoreDone(anyLong());
    }

    @Test
    void 抽取结果契约不符时核心终态失败() {
        when(storage.lock(55L)).thenReturn(settlement("PENDING", null,
                JsonUtil.toJson(new BookContinuity.State(2, "第三天", "摘要", List.of()))));

        assertEquals(ChapterSettlementCore.Outcome.FAILED, core.settle(55));

        verify(storage).markCoreFailed(eq(55L), org.mockito.ArgumentMatchers.contains("schemaVersion"));
    }

    @Test
    void 同章更旧版本已结算时登记后缀重建起点() {
        when(storage.lock(55L)).thenReturn(settlement("PENDING", null, EXTRACTION));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(storage.hasPendingPredecessor(8L, 7)).thenReturn(false);
        when(storage.settledRevision(51L, 55L)).thenReturn(1L);
        when(storage.markCoreDone(55L)).thenReturn(1);

        assertEquals(ChapterSettlementCore.Outcome.DONE, core.settle(55));

        verify(storage).markRebuildFrom(8L, 7);
        verify(storage).advanceWatermark(8L, 7);
    }

    @Test
    void 核心已完成或已终态失败时直接返回() {
        when(storage.lock(55L)).thenReturn(settlement("DONE", null, EXTRACTION));
        assertEquals(ChapterSettlementCore.Outcome.ALREADY_DONE, core.settle(55));

        when(storage.lock(56L)).thenReturn(settlement("SUPERSEDED", null, EXTRACTION));
        assertEquals(ChapterSettlementCore.Outcome.SUPERSEDED, core.settle(56));

        when(storage.lock(57L)).thenReturn(settlement("FAILED", "抽取契约失败", EXTRACTION));
        assertEquals(ChapterSettlementCore.Outcome.FAILED, core.settle(57));

        verifyNoInteractions(digests, events);
    }

    @Test
    void 记录不存在按缺位返回() {
        when(storage.lock(55L)).thenReturn(null);
        assertEquals(ChapterSettlementCore.Outcome.MISSING, core.settle(55));
        verifyNoInteractions(digests, events);
    }

    @Test
    void 状态推进冲突时抛出等待重投() {
        when(storage.lock(55L)).thenReturn(settlement("PENDING", null, EXTRACTION));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(storage.hasPendingPredecessor(8L, 7)).thenReturn(false);
        when(storage.settledRevision(51L, 55L)).thenReturn(null);
        when(storage.markCoreDone(55L)).thenReturn(0);

        assertThrows(com.linpj.novel.create.common.exception.BusinessException.class, () -> core.settle(55));
    }

    @Test
    void 摘要合并按整行裁剪且保留最新章() {
        StringBuilder existing = new StringBuilder();
        for (int i = 1; i <= 40; i++) {
            existing.append("第").append(i).append("章 标题：").append("很长的章摘要".repeat(60)).append('\n');
        }
        String merged = ChapterSettlementService.mergeDigest(existing.toString(), 41, "结尾", "大结局摘要");

        assertTrue(merged.length() <= 6000, "合并结果应受长度上限约束：" + merged.length());
        assertTrue(merged.endsWith("第41章 结尾：大结局摘要"), "最新章摘要必须保留");
        assertTrue(merged.startsWith("第"), "裁剪应从整行边界开始");
    }

    private BookSettlementMapper.Settlement settlement(String coreStatus, String coreFailure, String extraction) {
        return new BookSettlementMapper.Settlement(55L, 8L, 51L, 2L, 7, "雾港", coreStatus, coreFailure,
                "PENDING", 0, (Instant) null, "PENDING", 0, null, document(), extraction);
    }

    private String document() {
        return """
                {"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"雨夜，他推开了旧宅的门。"}]}]}
                """;
    }
}
