package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper;
import com.linpj.novel.create.module.creation.mapper.PlanProposalMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.plan.PlanProposalService;

/** A4：任务取消/封存时统一作废待处理作者请求与规划提案。 */
@Service
public class BookPendingService {
    /** 请求 */
    private final AuthorRequestMapper requests;
    /** 提议 */
    private final PlanProposalMapper proposals;

    public BookPendingService(AuthorRequestMapper requests, PlanProposalMapper proposals) {
        this.requests = requests;
        this.proposals = proposals;
    }

    /** 过期 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void expire(long runId) {
        requests.expire(runId);
        proposals.expire(runId);
    }

    /** A6：任务详情里展示的待处理卡点（刷新不丢）。 */
    public BookCreationRunVo.Pending pending(long runId) {
        return new BookCreationRunVo.Pending(
                AuthorRequestService.view(requests.findPending(runId)),
                PlanProposalService.view(proposals.findPending(runId)));
    }
}
