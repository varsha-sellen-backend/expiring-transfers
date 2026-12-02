package com.varshasellen.transfers.api;

public record Token(String value) {
    @Override
    public String toString() {
        return "Token[***]";
    }
}