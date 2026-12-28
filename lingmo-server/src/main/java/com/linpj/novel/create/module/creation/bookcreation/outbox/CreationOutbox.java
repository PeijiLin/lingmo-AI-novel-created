package com.linpj.novel.create.module.creation.bookcreation.outbox;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.CreationOutboxMapper;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;

/** 创建发件箱类 */
@Service
public class CreationOutbox {
    /** 映射器 */
    private final CreationOutboxMapper mapper;

    public CreationOutbox(CreationOutboxMapper mapper) {
        this.mapper = mapper;
    }

    /** 入队 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String businessKey, String eventType, String partitionKey, Object event) {
        schedule(businessKey, eventType, partitionKey, event, null);
    }

    /** schedule */
    @Transactional(propagation = Propagation.MANDATORY)
    public void schedule(String businessKey, String eventType, String partitionKey, Object event, Instant availableAt) {
        String payload = JsonUtil.toJson(event);
        if (mapper.enqueue(businessKey, eventType, partitionKey, payload, availableAt) == 0
                && !mapper.matches(businessKey, eventType, partitionKey, payload)) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书消息业务键已用于不同请求");
        }
    }

    /** 重开 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reopen(String key) {
        mapper.reopen(key);
    }
}
