package com.crossnet.transfer.security;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.SysRole;
import com.crossnet.transfer.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private JwtService jwtService;

    @BeforeEach
    void setUp() throws Exception {
        jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secret", "unit-test-secret-key-0123456789abcdef");
        ReflectionTestUtils.setField(jwtService, "expireHours", 1L);
        jwtService.init();
    }

    @Test
    void generatedTokenCanBeParsed() {
        User user = new User();
        user.setId(7L);
        user.setUsername("alice");
        user.setDisplayName("测试用户");
        SysRole role = new SysRole();
        role.setCode("USER");
        user.setRole(role);

        String token = jwtService.generateToken(user);

        assertTrue(jwtService.isValid(token));
        assertEquals("alice", jwtService.parseUsername(token));
    }

    @Test
    void tamperedTokenIsRejected() {
        User user = new User();
        user.setId(1L);
        user.setUsername("bob");
        String token = jwtService.generateToken(user);
        String tampered = token.substring(0, token.length() - 2) + "xx";

        assertFalse(jwtService.isValid(tampered));
    }

    @Test
    void garbageTokenIsRejected() {
        assertFalse(jwtService.isValid("not-a-jwt"));
    }

    @Test
    void downloadTokenBindsTaskAndUserAndRejectsAuthToken() {
        String token = jwtService.generateDownloadToken(42L, 9L);
        JwtService.DownloadToken parsed = jwtService.parseDownloadToken(token);
        assertEquals(42L, parsed.taskId());
        assertEquals(9L, parsed.userId());

        User user = new User();
        user.setId(9L);
        user.setUsername("bob");
        String authToken = jwtService.generateToken(user);
        ApiException ex = org.junit.jupiter.api.Assertions.assertThrows(ApiException.class,
                () -> jwtService.parseDownloadToken(authToken));
        assertEquals(403, ex.getStatus().value());

        String tampered = token.substring(0, token.length() - 2) + "xx";
        org.junit.jupiter.api.Assertions.assertThrows(ApiException.class,
                () -> jwtService.parseDownloadToken(tampered));
    }
}