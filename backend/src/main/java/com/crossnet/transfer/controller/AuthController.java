package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.LoginRequest;
import com.crossnet.transfer.dto.LoginResponse;
import com.crossnet.transfer.dto.UserDto;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.UserRepository;
import com.crossnet.transfer.security.CurrentUser;
import com.crossnet.transfer.security.JwtService;
import com.crossnet.transfer.service.AuditService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;

    public AuthController(UserRepository userRepository,
                          PasswordEncoder passwordEncoder,
                          JwtService jwtService,
                          AuditService auditService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditService = auditService;
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        User user = userRepository.findByUsername(request.username().trim())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "用户名或密码错误"));
        if (!passwordEncoder.matches(request.password(), user.getPassword())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }
        if (!user.isEnabled()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "账号已停用，请联系管理员");
        }
        auditService.recordFor(user, "登录系统", "USER", user.getId(), "登录成功");
        return ApiResponse.ok(new LoginResponse(jwtService.generateToken(user), UserDto.from(user)));
    }

    @GetMapping("/me")
    public ApiResponse<UserDto> me() {
        User user = userRepository.findById(CurrentUser.id())
                .orElseThrow(() -> ApiException.notFound("用户不存在"));
        return ApiResponse.ok(UserDto.from(user));
    }
}