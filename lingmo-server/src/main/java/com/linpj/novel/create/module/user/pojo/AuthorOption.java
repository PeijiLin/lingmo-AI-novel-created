package com.linpj.novel.create.module.user.pojo;

/** 问询决策卡的一个互斥选项；recommended 至多一项为 true。 */
public record AuthorOption(String id, String label, String description, Boolean recommended) {}
