package com.linpj.novel.create.module.user.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.user.mapper.PasswordResetRequestMapper;
import com.linpj.novel.create.module.user.mapper.UserInfoMapper;
import com.linpj.novel.create.module.user.entity.PasswordResetRequest;
import com.linpj.novel.create.module.user.entity.UserInfo;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** T6 找回密码申请单（降级版）：防枚举（恒返编号）、重复待处理去重、状态查询。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PasswordResetServiceTest {

    @Mock
    private PasswordResetRequestMapper requestMapper;
    @Mock
    private UserInfoMapper userInfoMapper;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOps;

    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        service = new PasswordResetService(requestMapper, userInfoMapper, redisTemplate);
    }

    private UserInfo existingUser() {
        UserInfo user = new UserInfo();
        user.setId(7L);
        user.setUsername("alice");
        return user;
    }

    @Test
    void 真实用户申请落库待处理并返回编号() {
        when(userInfoMapper.selectOne(any(Wrapper.class))).thenReturn(existingUser());
        when(requestMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(requestMapper.insert(any(PasswordResetRequest.class))).thenReturn(1);

        String requestNo = service.apply("alice", "qq12345", "1.2.3.4");

        assertNotNull(requestNo);
        ArgumentCaptor<PasswordResetRequest> captor = ArgumentCaptor.forClass(PasswordResetRequest.class);
        verify(requestMapper, times(1)).insert(captor.capture());
        assertEquals("alice", captor.getValue().getUsername());
        assertEquals("PENDING", captor.getValue().getStatus());
        assertEquals(requestNo, captor.getValue().getRequestNo());
    }

    @Test
    void 不存在的账号也返回编号但不落库_防枚举() {
        when(userInfoMapper.selectOne(any(Wrapper.class))).thenReturn(null);

        String requestNo = service.apply("ghost-user", null, "1.2.3.4");

        assertNotNull(requestNo);
        verify(requestMapper, never()).insert(any(PasswordResetRequest.class));
    }

    @Test
    void 已有待处理申请时不重复落库且不回存量编号_防枚举() {
        when(userInfoMapper.selectOne(any(Wrapper.class))).thenReturn(existingUser());
        PasswordResetRequest pending = new PasswordResetRequest();
        pending.setRequestNo("EXISTING123");
        pending.setUsername("alice");
        pending.setStatus("PENDING");
        when(requestMapper.selectOne(any(Wrapper.class))).thenReturn(pending);

        String first = service.apply("alice", "qq12345", "1.2.3.4");
        String second = service.apply("alice", "qq12345", "1.2.3.4");

        // 防枚举：已存在待处理单时也只回新随机号，与不存在账号的响应不可区分
        assertNotEquals("EXISTING123", first);
        assertNotEquals(first, second);
        verify(requestMapper, never()).insert(any(PasswordResetRequest.class));
    }

    @Test
    void 并发提交撞唯一键时回查既有待处理单编号() {
        when(userInfoMapper.selectOne(any(Wrapper.class))).thenReturn(existingUser());
        PasswordResetRequest raced = new PasswordResetRequest();
        raced.setRequestNo("EXISTING9");
        raced.setUsername("alice");
        raced.setStatus("PENDING");
        // 先查无待处理 → insert 撞部分唯一索引 → 回查到并发落库的既有单
        when(requestMapper.selectOne(any(Wrapper.class))).thenReturn(null, raced);
        when(requestMapper.insert(any(PasswordResetRequest.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("dup"));

        // 并发撞键后同样不回存量编号（防枚举），只回本次的新随机号
        assertNotEquals("EXISTING9", service.apply("alice", "qq12345", "1.2.3.4"));
    }

    @Test
    void 状态查询按编号返回状态或UNKNOWN() {
        PasswordResetRequest row = new PasswordResetRequest();
        row.setRequestNo("NO123");
        row.setStatus("PROCESSED");
        when(requestMapper.selectOne(any(Wrapper.class))).thenReturn(row, null);

        assertEquals("PROCESSED", service.statusOf("NO123", "1.2.3.4"));
        assertEquals("UNKNOWN", service.statusOf("NO404", "1.2.3.4"));
        assertTrue(List.of("PENDING", "PROCESSED", "REJECTED", "UNKNOWN").contains(service.statusOf("NO123", "1.2.3.4")));
    }

    @Test
    void 同IP窗口内申请超过上限被限流拒绝() {
        when(valueOps.increment(any(String.class))).thenReturn(6L);

        assertThrows(BusinessException.class, () -> service.apply("alice", "x", "1.2.3.4"));
        verify(userInfoMapper, never()).selectOne(any(Wrapper.class));
    }
}
