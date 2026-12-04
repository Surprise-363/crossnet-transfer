package com.crossnet.transfer.dto;

public record LoginResponse(String token, UserDto user) {
}