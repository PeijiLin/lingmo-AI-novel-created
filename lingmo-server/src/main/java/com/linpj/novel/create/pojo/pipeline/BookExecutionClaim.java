package com.linpj.novel.create.pojo.pipeline;

public record BookExecutionClaim(long taskId, long bookId, long planId, long generation, String params) {
}
