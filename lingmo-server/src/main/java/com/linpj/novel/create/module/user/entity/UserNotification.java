package com.linpj.novel.create.module.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 站内通知（T7）：整书卡点/待处理等异步事件的站内信，未读在顶栏汇总。
 * link 为前端路由（站内跳转），不存外链。
 */
@Data
@TableName(value = "user_notification")
public class UserNotification implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String type;

    private String title;

    private String content;

    private String link;

    /** 0-未读 1-已读 */
    private Integer isRead;

    private Date readAt;

    /** 乐观锁位：标记已读时自增（重复标记由 is_read=0 条件幂等拦截） */
    private Integer version;

    private Date createTime;

    private static final long serialVersionUID = 1L;
}
