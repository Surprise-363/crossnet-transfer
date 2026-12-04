package com.crossnet.transfer.dto;

import java.nio.file.Path;

public record DownloadFileDto(Path path, String fileName, long size) {
}