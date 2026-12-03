package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.mapper.novel.CreationOutboxMapper;
import com.linpj.novel.create.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreationOutbox {
    private final CreationOutboxMapper mapper;

    public CreationOutbox(CreationOutboxMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String businessKey, String eventType, String partitionKey, Object event) {
        String payload = JsonUtil.toJson(event);
        if (mapper.enqueue(businessKey, eventType, partitionKey, payload) == 0
                && !mapper.matches(businessKey, eventType, partitionKey, payload)) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书消息业务键已用于不同请求");
        }
    }
}
