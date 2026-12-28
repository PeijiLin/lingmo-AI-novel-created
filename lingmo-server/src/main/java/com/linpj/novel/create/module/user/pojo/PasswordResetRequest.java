package com.linpj.novel.create.module.user.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 找回密码申请单（T6 降级版）：无邮件通道时的运维处理流，状态机 PENDING → PROCESSED/REJECTED。
 * 处理手册见 sql/password_reset_requests.sql 头注释。
 */
@Data
@TableName(value = "password_reset_request")
public class PasswordResetRequest implements Serializable {

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 申请编号（回显给申请人查询进度；不存在的账号也会得到随机编号，防枚举） */
    private String requestNo;

    /** username */
    private String username;

    /** 申请人留的联系方式（自由文本，管理员据此回告临时密码） */
    private String contact;

    /** 状态 */
    private String status;

    /** 创建时间 */
    private Date createTime;

    /** processed时间 */
    private Date processedAt;

    /** 序列化版本号 */
    private static final long serialVersionUID = 1L;
}
