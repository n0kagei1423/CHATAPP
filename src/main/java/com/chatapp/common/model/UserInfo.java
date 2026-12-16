package com.chatapp.common.model;

public record UserInfo(String username, boolean online, String publicKeyFingerprint) {
    @Override
    public String toString() {
        return (online ? "● " : "○ ") + username;
    }
}
