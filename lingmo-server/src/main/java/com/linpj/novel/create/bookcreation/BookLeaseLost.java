package com.linpj.novel.create.bookcreation;

public final class BookLeaseLost extends RuntimeException {
    public BookLeaseLost() {
        super("整书执行租约已失效");
    }
}
