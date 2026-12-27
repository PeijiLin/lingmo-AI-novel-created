package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.module.creation.mapper.BookAdoptionMapper;
import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.BookRunRevisionMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionRequest;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionRequest.Selection;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.outbox.CreationOutbox;

public class BookAdoptionServiceTest {
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final BookPlanMapper books = mock(BookPlanMapper.class);
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookRunRevisionMapper revisions = mock(BookRunRevisionMapper.class);
    private final CreateBookMapper drafts = mock(CreateBookMapper.class);
    private final BookChapterExecutionMapper chapters = mock(BookChapterExecutionMapper.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final BookAdoptionMapper storage = mock(BookAdoptionMapper.class);
    private final BookOwnershipService ownership = mock(BookOwnershipService.class);
    private final CreationOutbox outbox = mock(CreationOutbox.class);
    private final BookAdoptionService service = new BookAdoptionService(books, runs, revisions, drafts, chapters, inputs,
            storage, ownership, outbox);

    @BeforeEach
    void ownedBook() {
        when(books.lockBook(8L)).thenReturn(8L);
        when(ownership.requireCurrentUser()).thenReturn(13L);
        var book = new BookInfo();
        book.setAuthorId(15L);
        when(ownership.requireOwnedBook(8L)).thenReturn(book);
    }

    @Test
    void fillsExistingPlaceholderAndCreatesNextChapterAndReplaysOriginalReceipt() {
        var placeholder = draft(51L, 1, 2L, Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph"))));
        when(drafts.selectList(any())).thenReturn(List.of(placeholder));
        when(runs.lockOwned(8L, 31L)).thenReturn(run("READY", 4, null));
        when(runs.chapters(31L)).thenReturn(List.of(candidate(first, 1, 81, 71, "READY"), candidate(second, 2, 82, 72, "READY")));
        ready(first, 1, 81, 71, 51L, 2L);
        ready(second, 2, 82, 72, null, null);
        when(storage.fillPlaceholder(eq(8L), eq(51L), eq(1), eq(2L), anyString(), eq(4))).thenReturn(1);
        when(storage.insertDraft(eq(8L), eq(2), eq(15L), eq("第2章"), anyString(), eq(4))).thenReturn(52L);
        when(storage.insertSettlement(eq(8L), eq(31L), eq(1), eq(81L), eq(51L), eq(3L), anyString(), eq(13L))).thenReturn(61L);
        when(storage.insertSettlement(eq(8L), eq(31L), eq(2), eq(82L), eq(52L), eq(1L), anyString(), eq(13L))).thenReturn(62L);
        when(storage.markAdopted(eq(31L), anyString(), anyLong(), eq(1))).thenReturn(1);
        when(runs.transition(31L, 4L, "READY", null, null)).thenReturn(1);
        when(storage.record(eq(31L), eq(4L), anyString(), anyString())).thenReturn(1);
        var request = new BookAdoptionRequest(4, List.of(new Selection(first, 81, 1, 51L, 2L),
                new Selection(second, 82, 1, null, null)));

        var adopted = service.adopt(8L, 31L, request);
        assertEquals(List.of(51L, 52L), adopted.chapters().stream().map(c -> c.draftId()).toList());
        assertEquals(List.of(3L, 1L), adopted.chapters().stream().map(c -> c.contentRevision()).toList());
        var fingerprint = ArgumentCaptor.forClass(String.class);
        var result = ArgumentCaptor.forClass(String.class);
        verify(storage).record(eq(31L), eq(4L), fingerprint.capture(), result.capture());
        when(runs.lockOwned(8L, 31L)).thenReturn(run("CANCELLED", 6, "SUPERSEDED"));
        when(storage.receipt(31L, 4L)).thenReturn(new BookAdoptionMapper.Receipt(fingerprint.getValue(), result.getValue()));

        assertEquals(adopted, service.adopt(8L, 31L, request));
        verify(outbox).enqueue("chapter-settlement:51:3", BookAdoptionService.SETTLEMENT_EVENT, "8",
                new BookAdoptionService.SettlementEvent(61, 8, 51, 3, 1));
        verify(outbox).enqueue("chapter-settlement:52:1", BookAdoptionService.SETTLEMENT_EVENT, "8",
                new BookAdoptionService.SettlementEvent(62, 8, 52, 1, 2));
        verifyNoMoreInteractions(outbox);
    }

    @Test
    void conflictInSecondChapterAbortsBeforeWritingAnyDraft() {
        when(runs.lockOwned(8L, 31L)).thenReturn(run("PAUSED", 4, null));
        when(runs.chapters(31L)).thenReturn(List.of(candidate(first, 1, 81, 71, "READY"), candidate(second, 2, 82, 72, "READY")));
        when(drafts.selectList(any())).thenReturn(List.of(draft(52, 2, 3, "作者已填正文")));
        ready(first, 1, 81, 71, null, null);
        ready(second, 2, 82, 72, 52L, 2L);

        var error = assertThrows(BookAdoptionService.Conflict.class, () -> service.adopt(8, 31,
                new BookAdoptionRequest(4, List.of(new Selection(first, 81, 1, null, null),
                        new Selection(second, 82, 1, 52L, 2L)))));

        assertEquals("DRAFT_VERSION", error.result().conflicts().get(0).type());
        assertEquals(52L, error.result().conflicts().get(0).draftId());
        assertEquals(3L, error.result().conflicts().get(0).contentRevision());
        verify(storage, never()).insertDraft(anyLong(), anyInt(), anyLong(), anyString(), anyString(), anyInt());
        verifyNoInteractions(outbox);
    }

    @Test
    void verifiesPreviouslyAdoptedDraftsBeforeAcceptingMoreChapters() {
        when(runs.lockOwned(8L, 31L)).thenReturn(run("READY", 5, null));
        when(runs.chapters(31L)).thenReturn(List.of(candidate(first, 1, 81, 71, "ADOPTED"), candidate(second, 2, 82, 72, "READY")));
        when(chapters.adoptedDrafts(31L, 2)).thenReturn(List.of(new BookContinuationBaseline.DraftRef(51, 1, 1)));
        when(drafts.selectList(any())).thenReturn(List.of(draft(51, 1, 2, "作者修改采用稿")));
        var error = assertThrows(BookAdoptionService.Conflict.class, () -> service.adopt(8, 31,
                new BookAdoptionRequest(5, List.of(new Selection(second, 82, 1, null, null)))));
        assertEquals("BASELINE_CHANGED", error.result().conflicts().get(0).type());
        verifyNoInteractions(inputs, outbox);
    }

    @Test
    void adoptsNextChapterAfterPriorBaselineRevisionRebasedEvenAfterFirstAdoption() {
        // 复现 run25：基线仍记第 1/2 章旧修订号，但候选生成时已按当前正文（快照）冻结；
        // 第 3 章采用后，第 4 章不应被过期的基线修订号卡住。
        var key3 = UUID.randomUUID();
        var key4 = UUID.randomUUID();
        var baseline = new BookContinuationBaseline(3,
                List.of(new BookContinuationBaseline.DraftRef(57, 1, 2),
                        new BookContinuationBaseline.DraftRef(59, 2, 1)), List.of());
        when(runs.lockOwned(8L, 31L)).thenReturn(new BookCreationRunMapper.Run(31, 8, 12, 3, null, "WORKFLOW",
                "STANDARD", 3, 4, JsonUtil.toJson(baseline), "{}", "READY", 5, false, false, null, null, "key"));
        when(runs.chapters(31L)).thenReturn(List.of(candidate(key3, 3, 83, 73, "ADOPTED"),
                candidate(key4, 4, 84, 74, "READY")));
        when(chapters.adoptedDrafts(31L, 4)).thenReturn(List.of(new BookContinuationBaseline.DraftRef(70, 3, 1)));
        when(drafts.selectList(any())).thenReturn(List.of(draft(57, 1, 3, "第一章当前正文"),
                draft(59, 2, 2, "第二章当前正文"), draft(70, 3, 1, "第三章已采用")));
        ready(key4, 4, 84, 74, null, null);
        when(storage.insertDraft(eq(8L), eq(4), eq(15L), eq("第4章"), anyString(), eq(4))).thenReturn(54L);
        when(storage.insertSettlement(eq(8L), eq(31L), eq(4), eq(84L), eq(54L), eq(1L), anyString(), eq(13L)))
                .thenReturn(64L);
        when(storage.markAdopted(eq(31L), eq(key4.toString()), eq(84L), eq(1))).thenReturn(1);
        when(runs.transition(31L, 5L, "READY", null, null)).thenReturn(1);
        when(storage.record(eq(31L), eq(5L), anyString(), anyString())).thenReturn(1);
        when(runs.updateBaseline(eq(31L), anyString())).thenReturn(1);

        var adopted = service.adopt(8L, 31L,
                new BookAdoptionRequest(5, List.of(new Selection(key4, 84, 1, null, null))));

        assertEquals(4, adopted.chapters().get(0).ordinal());
        var baselineCaptor = ArgumentCaptor.forClass(String.class);
        verify(runs).updateBaseline(eq(31L), baselineCaptor.capture());
        var refreshed = JsonUtil.fromJson(baselineCaptor.getValue(), BookContinuationBaseline.class);
        assertEquals(List.of(new BookContinuationBaseline.DraftRef(57, 1, 3),
                new BookContinuationBaseline.DraftRef(59, 2, 2)), refreshed.prefix());
    }

    @Test
    void editorDocumentKeepsParagraphStructureWithoutEmptyParagraphs() {
        // P0：空行只分段不带空段（与前端 textToTiptapDoc 同构）；plainText 按段以换行连接
        assertEquals("甲乙\n丙丁", ChapterText.plainText(BookAdoptionService.document("甲乙\n\n丙丁")));
        assertEquals(2, ((List<?>) JsonUtil.fromJson(BookAdoptionService.document("甲乙\n\n丙丁"), Map.class)
                .get("content")).size());
    }

    @Test
    void overwritesPlaceholderWithNonTextEditorContentViaFillPlaceholder() {
        when(runs.lockOwned(8L, 31L)).thenReturn(run("PAUSED", 4, null));
        when(runs.chapters(31L)).thenReturn(List.of(candidate(first, 1, 81, 71, "READY")));
        when(drafts.selectList(any())).thenReturn(List.of(draft(51, 1, 2,
                Map.of("type", "doc", "content", List.of(Map.of("type", "horizontalRule"))))));
        ready(first, 1, 81, 71, 51L, 2L);
        when(storage.fillPlaceholder(eq(8L), eq(51L), eq(1), eq(2L), anyString(), eq(4))).thenReturn(1);
        when(storage.insertSettlement(eq(8L), eq(31L), eq(1), eq(81L), eq(51L), eq(3L), anyString(), eq(13L))).thenReturn(61L);
        when(storage.markAdopted(eq(31L), anyString(), anyLong(), eq(1))).thenReturn(1);
        when(runs.transition(31L, 4L, "PAUSED", null, null)).thenReturn(1);
        when(storage.record(eq(31L), eq(4L), anyString(), anyString())).thenReturn(1);

        var adopted = service.adopt(8L, 31L,
                new BookAdoptionRequest(4, List.of(new Selection(first, 81, 1, 51L, 2L))));

        assertEquals(51L, adopted.chapters().get(0).draftId());
        assertEquals(3L, adopted.chapters().get(0).contentRevision());
        verify(storage).fillPlaceholder(eq(8L), eq(51L), eq(1), eq(2L), anyString(), eq(4));
        verify(outbox).enqueue("chapter-settlement:51:3", BookAdoptionService.SETTLEMENT_EVENT, "8",
                new BookAdoptionService.SettlementEvent(61, 8, 51, 3, 1));
    }

    @Test
    void trialWaitingConfirmationCanAdoptFirstChapter() {
        // 复现 2b1d264 修复：试写首章完成进入 WAITING_CONFIRMATION+TRIAL 后点「采用 AI 稿」
        // 不应再被 RUN_STATUS 拒绝（修复前 ADOPTABLE 集合缺该状态）
        when(runs.lockOwned(8L, 31L)).thenReturn(run("WAITING_CONFIRMATION", 4, "TRIAL", null));
        when(runs.chapters(31L)).thenReturn(List.of(candidate(first, 1, 81, 71, "READY")));
        when(drafts.selectList(any())).thenReturn(List.of(draft(51, 1, 2,
                Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph"))))));
        ready(first, 1, 81, 71, 51L, 2L);
        when(storage.fillPlaceholder(eq(8L), eq(51L), eq(1), eq(2L), anyString(), eq(4))).thenReturn(1);
        when(storage.insertSettlement(eq(8L), eq(31L), eq(1), eq(81L), eq(51L), eq(3L), anyString(), eq(13L))).thenReturn(61L);
        when(storage.markAdopted(eq(31L), anyString(), anyLong(), eq(1))).thenReturn(1);
        when(runs.transition(31L, 4L, "WAITING_CONFIRMATION", "TRIAL", null)).thenReturn(1);
        when(storage.record(eq(31L), eq(4L), anyString(), anyString())).thenReturn(1);

        var adopted = service.adopt(8L, 31L,
                new BookAdoptionRequest(4, List.of(new Selection(first, 81, 1, 51L, 2L))));

        assertEquals(51L, adopted.chapters().get(0).draftId());
        assertEquals(3L, adopted.chapters().get(0).contentRevision());
        verify(runs).transition(31L, 4L, "WAITING_CONFIRMATION", "TRIAL", null);
    }

    @Test
    void nonTrialWaitingConfirmationCannotAdopt() {
        // 分支必须收窄：WAITING_CONFIRMATION 但 waiting_reason 非 TRIAL（如 PLAN_CHANGE）仍不可采用
        when(runs.lockOwned(8L, 31L)).thenReturn(run("WAITING_CONFIRMATION", 4, "PLAN_CHANGE", null));

        var error = assertThrows(BookAdoptionService.Conflict.class, () -> service.adopt(8, 31,
                new BookAdoptionRequest(4, List.of(new Selection(first, 81, 1, null, null)))));

        assertEquals("RUN_STATUS", error.result().conflicts().get(0).type());
        verifyNoInteractions(drafts, chapters, inputs, outbox);
    }

    private static BookCreationRunMapper.Run run(String status, long version, String detail) {
        return run(status, version, null, detail);
    }

    private static BookCreationRunMapper.Run run(String status, long version, String waitingReason, String detail) {
        return new BookCreationRunMapper.Run(31, 8, 12, 3, null, "WORKFLOW", "STANDARD", 1, 2,
                JsonUtil.toJson(BookContinuationBaseline.empty()), "{}", status, version, false, false, waitingReason, detail, "key");
    }

    private static BookCreationRunMapper.Chapter candidate(UUID key, int ordinal, long candidate, long snapshot, String status) {
        return new BookCreationRunMapper.Chapter(key.toString(), ordinal, status, 1, 100L + ordinal, "COMPLETED", null,
                candidate, snapshot, "甲乙\n\n丙丁", true, 1000);
    }

    private void ready(UUID key, int ordinal, long candidate, long snapshot, Long placeholder, Long version) {
        var fingerprint = "frozen-" + ordinal;
        var card = new ChapterCard(key, "第" + ordinal + "章", "渡河", "相逢", 1000, null);
        when(runs.candidate(31L, key.toString())).thenReturn(
                new BookCreationRunMapper.Candidate(candidate, 1, "甲乙\n\n丙丁", null, snapshot, fingerprint));
        when(inputs.load(snapshot, fingerprint, 31L, key, 8L, 12L)).thenReturn(
                new BookCreationSnapshot(1, 31, 8, 12, 3, key, ordinal, 1, card, placeholder, version, null, null,
                        List.of(), null, List.of(), List.of(), List.of(), null, List.of(), false));
        var item = mock(BookChapterExecutionMapper.Item.class);
        when(inputs.lockConfirmedItem(31L, key)).thenReturn(item);
        when(inputs.freezeForAdoption(item)).thenReturn(new BookCreationContextService.Frozen(snapshot, fingerprint));
    }

    private static CreateBook draft(long id, int ordinal, long version, Object text) {
        var draft = new CreateBook();
        draft.setId(id);
        draft.setBookId(8L);
        draft.setNumber(ordinal);
        draft.setContentRevision(version);
        draft.setContent(text);
        return draft;
    }
}
