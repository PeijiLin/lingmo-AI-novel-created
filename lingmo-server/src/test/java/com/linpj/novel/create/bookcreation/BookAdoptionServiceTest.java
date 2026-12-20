package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookAdoptionMapper;
import com.linpj.novel.create.mapper.novel.BookChapterExecutionMapper;
import com.linpj.novel.create.mapper.novel.BookChapterWorkingCopyMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookPlanMapper;
import com.linpj.novel.create.mapper.novel.BookRunRevisionMapper;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.pojo.dto.BookAdoptionRequest;
import com.linpj.novel.create.pojo.dto.BookAdoptionRequest.Selection;
import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.entity.BookChapterWorkingCopy;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent.ChapterCard;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.service.BookOwnershipService;
import com.linpj.novel.create.utils.ChapterText;
import com.linpj.novel.create.utils.JsonUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookAdoptionServiceTest {
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final BookPlanMapper books = mock(BookPlanMapper.class);
    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookRunRevisionMapper revisions = mock(BookRunRevisionMapper.class);
    private final CreateBookMapper drafts = mock(CreateBookMapper.class);
    private final BookChapterExecutionMapper chapters = mock(BookChapterExecutionMapper.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final BookChapterWorkingCopyMapper workingCopies = mock(BookChapterWorkingCopyMapper.class);
    private final BookAdoptionMapper storage = mock(BookAdoptionMapper.class);
    private final BookOwnershipService ownership = mock(BookOwnershipService.class);
    private final CreationOutbox outbox = mock(CreationOutbox.class);
    private final BookAdoptionService service = new BookAdoptionService(books, runs, revisions, drafts, chapters, inputs,
            storage, workingCopies, ownership, outbox);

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
    void adoptsReviewedWorkingCopyTextInsteadOfCandidate() {
        when(runs.lockOwned(8L, 31L)).thenReturn(run("PAUSED", 4, null));
        when(runs.chapters(31L)).thenReturn(List.of(candidate(first, 1, 81, 71, "READY")));
        when(drafts.selectList(any())).thenReturn(List.of(draft(51, 1, 2, "占位")));
        ready(first, 1, 81, 71, 51L, 2L);
        when(workingCopies.find(31L, first)).thenReturn(workingCopy(2L, 81L, "作者定稿正文。", "FRESH", 2L,
                reviewJson("MEDIUM")));
        when(storage.fillPlaceholder(eq(8L), eq(51L), eq(1), eq(2L), anyString(),
                eq(ChapterText.countWords("作者定稿正文。")))).thenReturn(1);
        when(storage.insertSettlement(eq(8L), eq(31L), eq(1), eq(81L), eq(51L), eq(3L), anyString(), eq(13L))).thenReturn(61L);
        when(storage.markAdopted(eq(31L), anyString(), anyLong(), eq(1))).thenReturn(1);
        when(runs.transition(31L, 4L, "PAUSED", null, null)).thenReturn(1);
        when(storage.record(eq(31L), eq(4L), anyString(), anyString())).thenReturn(1);

        service.adopt(8L, 31L, new BookAdoptionRequest(4,
                List.of(new Selection(first, 81, 1, 51L, 2L, 2L))));

        var document = ArgumentCaptor.forClass(String.class);
        verify(storage).fillPlaceholder(eq(8L), eq(51L), eq(1), eq(2L), document.capture(),
                eq(ChapterText.countWords("作者定稿正文。")));
        assertEquals("作者定稿正文。", ChapterText.plainText(document.getValue()));
    }

    @Test
    void rejectsWorkingCopyAdoptionWhenReviewIsStaleOrHasHighIssue() {
        when(runs.lockOwned(8L, 31L)).thenReturn(run("PAUSED", 4, null));
        when(runs.chapters(31L)).thenReturn(List.of(candidate(first, 1, 81, 71, "READY")));
        when(drafts.selectList(any())).thenReturn(List.of(draft(51, 1, 2, "占位")));
        ready(first, 1, 81, 71, 51L, 2L);
        when(workingCopies.find(31L, first)).thenReturn(workingCopy(2L, 81L, "作者正文。", "FRESH", 1L,
                reviewJson("LOW")));
        var stale = assertThrows(BookAdoptionService.Conflict.class, () -> service.adopt(8L, 31L,
                new BookAdoptionRequest(4, List.of(new Selection(first, 81, 1, 51L, 2L, 2L)))));
        assertEquals("REVIEW_STALE", stale.result().conflicts().get(0).type());

        when(workingCopies.find(31L, first)).thenReturn(workingCopy(2L, 81L, "作者正文。", "FRESH", 2L,
                reviewJson("HIGH")));
        var high = assertThrows(BookAdoptionService.Conflict.class, () -> service.adopt(8L, 31L,
                new BookAdoptionRequest(4, List.of(new Selection(first, 81, 1, 51L, 2L, 2L)))));
        assertEquals("REVIEW_HIGH", high.result().conflicts().get(0).type());
        verify(storage, never()).fillPlaceholder(anyLong(), anyLong(), anyInt(), anyLong(), anyString(), anyInt());
        verifyNoInteractions(outbox);
    }

    private static BookChapterWorkingCopy workingCopy(long revision, long candidateId, String content,
                                                      String reviewStatus, long reviewedRevision, String report) {
        var copy = new BookChapterWorkingCopy();
        copy.setRunId(31L);
        copy.setChapterKey(UUID.randomUUID());
        copy.setBaseCandidateId(candidateId);
        copy.setWorkingRevision(revision);
        copy.setContent(content);
        copy.setWordCount(ChapterText.countWords(content));
        copy.setReviewStatus(reviewStatus);
        copy.setReviewedRevision(reviewedRevision);
        copy.setReviewReport(report);
        return copy;
    }

    private static String reviewJson(String severity) {
        var report = new ReviewReport();
        report.setOverallScore(8);
        report.setApproved(!"HIGH".equals(severity));
        if (!"LOW".equals(severity)) {
            var issue = new com.linpj.novel.create.pojo.pipeline.Issue();
            issue.setSeverity(severity);
            issue.setProblem("问题");
            report.setIssues(new java.util.ArrayList<>(List.of(issue)));
        }
        return JsonUtil.toJson(report);
    }

    private static BookCreationRunMapper.Run run(String status, long version, String detail) {
        return new BookCreationRunMapper.Run(31, 8, 12, 3, null, "WORKFLOW", "STANDARD", 1, 2,
                JsonUtil.toJson(BookContinuationBaseline.empty()), "{}", status, version, false, false, null, detail, "key");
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
        when(inputs.freeze(item)).thenReturn(new BookCreationContextService.Frozen(snapshot, fingerprint));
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
