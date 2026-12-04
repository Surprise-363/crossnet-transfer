package com.crossnet.transfer.dto;

public record CompleteUploadResponse(String sha256, long fileSize) {
}