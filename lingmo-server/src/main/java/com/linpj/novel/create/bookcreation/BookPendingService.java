package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.AuthorRequestMapper;
import com.linpj.novel.create.mapper.novel.PlanProposalMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A4：任务取消/封存时统一作废待处理作者请求与规划提案。 */
@Service
public class BookPendingService {
    private final AuthorRequestMapper requests;
    private final PlanProposalMapper proposals;

    public BookPendingService(AuthorRequestMapper requests, PlanProposalMapper proposals) {
        this.requests = requests;
        this.proposals = proposals;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void expire(long runId) {
        requests.expire(runId);
        proposals.expire(runId);
    }
}
