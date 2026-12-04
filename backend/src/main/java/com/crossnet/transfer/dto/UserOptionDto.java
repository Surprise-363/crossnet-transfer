package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.User;

public record UserOptionDto(Long id, String username, String displayName, String zone) {

    public static UserOptionDto from(User user) {
        return new UserOptionDto(user.getId(), user.getUsername(), user.getDisplayName(),
                user.getZone() == null ? null : user.getZone().getCode());
    }
}