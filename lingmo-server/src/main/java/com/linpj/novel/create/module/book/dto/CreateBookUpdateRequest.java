package com.linpj.novel.create.module.book.dto;

/** Fields the author may change through the chapter editor. */
public record CreateBookUpdateRequest(Long id, String title, String synopsis, Integer wordCount,
                                      Object content, Long expectedContentRevision) {
}
