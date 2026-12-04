package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.CreateUserRequest;
import com.crossnet.transfer.dto.UpdateUserRequest;
import com.crossnet.transfer.dto.UserDto;
import com.crossnet.transfer.dto.UserOptionDto;
import com.crossnet.transfer.security.CurrentUser;
import com.crossnet.transfer.service.UserService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/options")
    public ApiResponse<List<UserOptionDto>> options(@RequestParam(required = false) String zone) {
        return ApiResponse.ok(userService.options(CurrentUser.id(), zone));
    }

    @GetMapping("/approvers")
    public ApiResponse<List<UserOptionDto>> approvers() {
        return ApiResponse.ok(userService.approvers(CurrentUser.id()));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('admin:access')")
    public ApiResponse<List<UserDto>> list() {
        return ApiResponse.ok(userService.listAll());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('admin:access')")
    public ApiResponse<UserDto> create(@Valid @RequestBody CreateUserRequest request) {
        return ApiResponse.ok(userService.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('admin:access')")
    public ApiResponse<UserDto> update(@PathVariable Long id,
                                       @Valid @RequestBody UpdateUserRequest request) {
        return ApiResponse.ok(userService.update(id, request));
    }
}