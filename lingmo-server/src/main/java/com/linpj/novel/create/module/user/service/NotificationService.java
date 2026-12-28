package com.linpj.novel.create.module.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.linpj.novel.create.module.user.mapper.AuthorInfoMapper;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.user.mapper.UserNotificationMapper;
import com.linpj.novel.create.module.user.pojo.AuthorInfo;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.user.pojo.UserNotification;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/**
 * 站内通知服务（T7）：写入/本人列表/未读数/标记已读，全部按登录用户隔离。
 * 写入失败只记日志不抛异常——通知是观测能力，绝不阻断整书推进主链路。
 */
@Slf4j
@Service
public class NotificationService {

    /** MAXCONTENTLENGTH */
    private static final int MAX_CONTENT_LENGTH = 500;

    /** 用户Notification数据访问接口 */
    private final UserNotificationMapper notificationMapper;
    /** 书籍信息映射器 */
    private final BookInfoMapper bookInfoMapper;
    /** 作者信息映射器 */
    private final AuthorInfoMapper authorInfoMapper;

    public NotificationService(UserNotificationMapper notificationMapper,
                               BookInfoMapper bookInfoMapper,
                               AuthorInfoMapper authorInfoMapper) {
        this.notificationMapper = notificationMapper;
        this.bookInfoMapper = bookInfoMapper;
        this.authorInfoMapper = authorInfoMapper;
    }

    /** 自身代理（终审修复）：内部调用 notify 必须走代理使 REQUIRES_NEW 生效。 */
    private NotificationService self;

    @Autowired
    public void setSelf(@Lazy NotificationService self) {
        this.self = self;
    }

    /** 委托 */
    private NotificationService delegate() {
        return self != null ? self : this;
    }

    /**
     * 独立新事务写入（终审 Important-1）：卡点/推进事务内调用时挂起外层事务单独提交，
     * PG 中途失败只回滚通知自身，不把外层事务打成 aborted 连带丢弃卡点与状态推进。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notify(Long userId, String type, String title, String content, String link) {
        if (userId == null || userId <= 0 || title == null || title.isBlank()) {
            return;
        }
        UserNotification row = new UserNotification();
        row.setUserId(userId);
        row.setType(type);
        row.setTitle(title);
        row.setContent(content == null ? null
                : content.length() > MAX_CONTENT_LENGTH ? content.substring(0, MAX_CONTENT_LENGTH) : content);
        row.setLink(link);
        row.setIsRead(0);
        row.setVersion(0);
        row.setCreateTime(new Date());
        notificationMapper.insert(row);
    }

    /** 按书找作者投递（卡点/待处理事件）；书籍或作者缺失时静默跳过。整体走独立新事务（见 notify）。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyBookAuthor(Long bookId, String type, String title, String content, String link) {
        if (bookId == null) return;
        BookInfo book = bookInfoMapper.selectById(bookId);
        if (book == null || book.getAuthorId() == null) return;
        AuthorInfo author = authorInfoMapper.selectById(book.getAuthorId());
        if (author == null || author.getUserId() == null) return;
        delegate().notify(author.getUserId(), type, title, content, link);
    }

    /** 列出Mine */
    public List<UserNotification> listMine(Long userId, int limit) {
        int size = Math.min(Math.max(limit, 1), 50);
        return notificationMapper.selectList(new LambdaQueryWrapper<UserNotification>()
                .eq(UserNotification::getUserId, userId)
                .orderByDesc(UserNotification::getCreateTime)
                .last("LIMIT " + size));
    }

    /** unread数量 */
    public long unreadCount(Long userId) {
        return notificationMapper.selectCount(new LambdaQueryWrapper<UserNotification>()
                .eq(UserNotification::getUserId, userId)
                .eq(UserNotification::getIsRead, 0));
    }

    /** 标记本人一条通知已读（重复标记幂等：仅未读行可更新）。 */
    public boolean markRead(Long userId, Long notificationId) {
        if (userId == null || notificationId == null) return false;
        UserNotification patch = new UserNotification();
        patch.setIsRead(1);
        patch.setReadAt(new Date());
        patch.setVersion(1);
        int updated = notificationMapper.update(patch, new LambdaUpdateWrapper<UserNotification>()
                .eq(UserNotification::getId, notificationId)
                .eq(UserNotification::getUserId, userId)
                .eq(UserNotification::getIsRead, 0));
        return updated == 1;
    }

    /** 标记全部读取 */
    public long markAllRead(Long userId) {
        UserNotification patch = new UserNotification();
        patch.setIsRead(1);
        patch.setReadAt(new Date());
        patch.setVersion(1);
        return notificationMapper.update(patch, new LambdaUpdateWrapper<UserNotification>()
                .eq(UserNotification::getUserId, userId)
                .eq(UserNotification::getIsRead, 0));
    }
}
