package com.linpj.novel.create.module.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.user.entity.AuthorInfo;
import com.linpj.novel.create.module.user.entity.UserInfo;
import com.linpj.novel.create.module.user.vo.UserProfileVo;
import com.linpj.novel.create.common.utils.FileUtil;
import com.linpj.novel.create.common.utils.JwtUtils;
import com.linpj.novel.create.common.utils.PasswordUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** C5 头像上传与账号注销（匿名化）服务测试。 */
class UserAvatarAndDeletionTest {

    private UserInfoServiceImpl service;
    private FileUtil fileUtil;
    private RedisTemplate<String, Object> redis;
    private SetOperations<String, Object> setOps;
    private UserInfo alice;

    @org.junit.jupiter.api.BeforeAll
    static void initEntityMetadata() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                UserInfo.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                AuthorInfo.class);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = spy(new UserInfoServiceImpl(mock(JwtUtils.class)));
        fileUtil = mock(FileUtil.class);
        ReflectionTestUtils.setField(service, "fileUtil", fileUtil);
        redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> valueOps = mock(ValueOperations.class);
        setOps = mock(SetOperations.class);
        ReflectionTestUtils.setField(service, "redisTemplate", redis);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(redis.opsForSet()).thenReturn(setOps);

        alice = new UserInfo();
        alice.setId(7L);
        alice.setUsername("alice");
        alice.setNickName("阿丽丝");
        alice.setPassword(PasswordUtil.encryptPassword("OldPass123!"));
        alice.setAccountBalance(100L);
        doReturn(alice).when(service).getById(7L);
        doReturn(true).when(service).updateById(any(UserInfo.class));
        UserStatusContext.set("userId", 7L);
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    private static MultipartFile image(String filename, String contentType, int size) {
        return new MockMultipartFile("file", filename, contentType, new byte[size]);
    }

    /** DEF-09：真实可解码图片字节（ImageIO 生成），供“合法上传”路径用 */
    private static byte[] realImageBytes(String format) {
        try {
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(img, format, out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 上传头像回写userPhoto并清理旧头像对象() {
        alice.setUserPhoto("http://minio/bucket/old.jpg");
        when(fileUtil.upload(any(byte[].class), anyString(), anyString())).thenReturn("http://minio/bucket/new.jpg");

        UserProfileVo vo = service.uploadAvatar(
                new MockMultipartFile("file", "me.jpg", "image/jpeg", realImageBytes("jpg")));

        assertEquals("http://minio/bucket/new.jpg", vo.getUserPhoto());
        ArgumentCaptor<UserInfo> captor = ArgumentCaptor.forClass(UserInfo.class);
        verify(service).updateById(captor.capture());
        assertEquals("http://minio/bucket/new.jpg", captor.getValue().getUserPhoto());
        verify(fileUtil).deleteByUrl("http://minio/bucket/old.jpg");
    }

    @Test
    void 头像超限与坏类型被拒不上传() {
        assertThrows(BusinessException.class,
                () -> service.uploadAvatar(image("big.png", "image/png", 2 * 1024 * 1024 + 1)));
        assertThrows(BusinessException.class,
                () -> service.uploadAvatar(image("anim.gif", "image/gif", 100)));
        verify(fileUtil, never()).upload(any(byte[].class), anyString(), anyString());
        verify(service, never()).updateById(any(UserInfo.class));
    }

    @Test
    void 头像落库失败清理新对象并抛错() {
        doReturn(false).when(service).updateById(any(UserInfo.class));
        when(fileUtil.upload(any(byte[].class), anyString(), anyString())).thenReturn("http://minio/bucket/new.jpg");

        assertThrows(BusinessException.class,
                () -> service.uploadAvatar(
                        new MockMultipartFile("file", "me.jpg", "image/jpeg", realImageBytes("jpg"))));

        verify(fileUtil).deleteByUrl("http://minio/bucket/new.jpg");
    }

    @Test
    void 注销需当前密码且成功后匿名化并撤销全部Refresh() {
        when(setOps.members("user:refresh_tokens:7")).thenReturn(Set.of("tok1"));
        com.linpj.novel.create.module.user.mapper.AuthorInfoMapper authorMapper =
                mock(com.linpj.novel.create.module.user.mapper.AuthorInfoMapper.class);
        ReflectionTestUtils.setField(service, "authorInfoMapper", authorMapper);
        AuthorInfo author = new AuthorInfo();
        author.setId(5L);
        author.setUserId(7L);
        author.setPenName("执墨君");
        when(authorMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class)))
                .thenReturn(author);
        when(authorMapper.update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1);
        doReturn(true).when(service).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        service.deleteAccount("OldPass123!", "Bearer current-token");

        // 置空类字段必须走 LambdaUpdateWrapper（MP 默认跳过 null 列）：断言 SET 子句与参数
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<UserInfo>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(service).update(captor.capture());
        @SuppressWarnings("unchecked")
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserInfo> wrapper =
                (com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserInfo>) captor.getValue();
        String sqlSet = wrapper.getSqlSet();
        org.junit.jupiter.api.Assertions.assertTrue(sqlSet.contains("username"), sqlSet);
        org.junit.jupiter.api.Assertions.assertTrue(sqlSet.contains("password"), sqlSet);
        org.junit.jupiter.api.Assertions.assertTrue(sqlSet.contains("user_photo"), sqlSet);
        java.util.Collection<Object> params = wrapper.getParamNameValuePairs().values();
        org.junit.jupiter.api.Assertions.assertTrue(params.stream().anyMatch(v -> "deleted_7".equals(String.valueOf(v))), params.toString());
        org.junit.jupiter.api.Assertions.assertTrue(params.stream().anyMatch(v -> "已注销用户".equals(String.valueOf(v))), params.toString());
        org.junit.jupiter.api.Assertions.assertTrue(params.stream().anyMatch(v -> "0".equals(String.valueOf(v))), params.toString());
        // 新密码是随机哈希：与旧密码不匹配（不可用旧密登录）
        String newHash = params.stream().map(String::valueOf)
                .filter(v -> v.startsWith("$2")).findFirst().orElseThrow();
        assertFalse(PasswordUtil.verifyPassword("OldPass123!", newHash));
        verify(service, never()).updateById(any(UserInfo.class));
        // 作者档案同步匿名化：笔名与邀请码清除，书籍保留但不再指向可识别身份
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<AuthorInfo>> authorCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(authorMapper).update(authorCaptor.capture());
        @SuppressWarnings("unchecked")
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AuthorInfo> authorWrapper =
                (com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AuthorInfo>) authorCaptor.getValue();
        org.junit.jupiter.api.Assertions.assertTrue(authorWrapper.getSqlSet().contains("pen_name"), authorWrapper.getSqlSet());
        org.junit.jupiter.api.Assertions.assertTrue(authorWrapper.getParamNameValuePairs().values().stream()
                .anyMatch(v -> "已注销作者".equals(String.valueOf(v))));
        verify(redis).delete("refresh_token:tok1");
        verify(redis).delete("user:refresh_tokens:7");
    }

    @Test
    void 注销密码错误被拒不改动任何行() {
        BusinessException error = assertThrows(BusinessException.class, () -> service.deleteAccount("WrongPass123!", "Bearer current-token"));

        assertEquals(ErrorCode.PASSWORD_ERROR.getCode(), error.getCode());
        verify(service, never()).update(any(Wrapper.class));
        verify(service, never()).updateById(any(UserInfo.class));
    }

    @Test
    void 注销空密码被拒() {
        assertThrows(BusinessException.class, () -> service.deleteAccount("  ", "Bearer current-token"));
        verify(service, never()).update(any(Wrapper.class));
        verify(service, never()).updateById(any(UserInfo.class));
    }

    @Test
    void 未登录注销被拒() {
        UserStatusContext.clear();
        BusinessException error = assertThrows(BusinessException.class, () -> service.deleteAccount("OldPass123!", "Bearer current-token"));
        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
        assertTrue(alice.getUsername().equals("alice"));
    }
}
