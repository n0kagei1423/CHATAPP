package com.chatapp.common.model;

public record FileTransferMeta(
        String transferId,
        String sender,
        String target,
        boolean isGroup,
        String fileName,
        long fileSize,
        int totalChunks,
        String sha256
) {}
