package com.crossnet.transfer.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * IPv4 CIDR 解析/匹配/排除/重叠/非法格式单元测试。
 */
class IpUtilTest {

    @Test
    void convertsIpv4ToUnsignedLong() {
        assertEquals(0L, IpUtil.ipv4ToLong("0.0.0.0"));
        assertEquals(3232235777L, IpUtil.ipv4ToLong("192.168.1.1"));
        assertEquals(4294967295L, IpUtil.ipv4ToLong("255.255.255.255"));
        assertEquals(2130706433L, IpUtil.ipv4ToLong("127.0.0.1"));
    }

    @Test
    void matchesCidrWithinAndOutsideSubnet() {
        assertTrue(IpUtil.matches("192.168.113.50", "192.168.113.0/24"));
        assertTrue(IpUtil.matches("192.168.113.0", "192.168.113.0/24"));
        assertTrue(IpUtil.matches("192.168.113.255", "192.168.113.0/24"));
        assertFalse(IpUtil.matches("192.168.114.1", "192.168.113.0/24"));
        assertFalse(IpUtil.matches("10.0.0.1", "192.168.113.0/24"));
        // /32 精确匹配
        assertTrue(IpUtil.matches("127.0.0.1", "127.0.0.1/32"));
        assertFalse(IpUtil.matches("127.0.0.2", "127.0.0.1/32"));
        // 裸 IP 视为 /32
        assertTrue(IpUtil.matches("192.168.3.50", "192.168.3.50"));
        assertFalse(IpUtil.matches("192.168.3.51", "192.168.3.50"));
        // /0 匹配所有
        assertTrue(IpUtil.matches("8.8.8.8", "0.0.0.0/0"));
        // 非整字节前缀
        assertTrue(IpUtil.matches("192.168.113.130", "192.168.113.128/25"));
        assertFalse(IpUtil.matches("192.168.113.127", "192.168.113.128/25"));
    }

    @Test
    void matchesAnyAcrossMultipleRangesAndExcludeSemantics() {
        String ranges = "192.168.113.0/24, 10.0.0.0/8\n172.16.0.0/12";
        assertTrue(IpUtil.matchesAny("192.168.113.50", ranges));
        assertTrue(IpUtil.matchesAny("10.1.2.3", ranges));
        assertTrue(IpUtil.matchesAny("172.16.5.5", ranges));
        assertFalse(IpUtil.matchesAny("192.168.3.50", ranges));
        assertFalse(IpUtil.matchesAny("192.168.113.50", null));
        assertFalse(IpUtil.matchesAny("192.168.113.50", "  "));
        // 排除：命中 ipRanges 但落在 excludeRanges → 调用方据此剔除
        String ipRanges = "192.168.113.0/24";
        String excludeRanges = "192.168.113.128/25";
        assertTrue(IpUtil.matchesAny("192.168.113.50", ipRanges)
                && !IpUtil.matchesAny("192.168.113.50", excludeRanges));
        assertFalse(IpUtil.matchesAny("192.168.113.200", ipRanges)
                && !IpUtil.matchesAny("192.168.113.200", excludeRanges));
    }

    @Test
    void overlappingRangesBothMatch() {
        // 区域允许重叠：同一 IP 命中多个网段
        assertTrue(IpUtil.matches("192.168.113.50", "192.168.113.0/24"));
        assertTrue(IpUtil.matches("192.168.113.50", "192.168.0.0/16"));
        assertTrue(IpUtil.matchesAny("192.168.113.50", "192.168.0.0/16;192.168.113.0/24"));
    }

    @Test
    void splitsRangesOnCommaNewlineSemicolonAndWhitespace() {
        assertEquals(List.of("192.168.113.0/24", "10.0.0.0/8"),
                IpUtil.splitRanges("192.168.113.0/24,10.0.0.0/8"));
        assertEquals(List.of("192.168.113.0/24", "10.0.0.0/8"),
                IpUtil.splitRanges("192.168.113.0/24\n10.0.0.0/8\r\n"));
        assertEquals(List.of("1.1.1.1/32", "2.2.2.2/32"),
                IpUtil.splitRanges(" 1.1.1.1/32 ; 2.2.2.2/32 "));
        assertEquals(List.of(), IpUtil.splitRanges(null));
        assertEquals(List.of(), IpUtil.splitRanges("   "));
    }

    @Test
    void validatesCidrFormat() {
        assertTrue(IpUtil.isValidCidr("192.168.113.0/24"));
        assertTrue(IpUtil.isValidCidr("127.0.0.1/32"));
        assertTrue(IpUtil.isValidCidr("0.0.0.0/0"));
        assertTrue(IpUtil.isValidCidr("10.0.0.1"));
        assertFalse(IpUtil.isValidCidr("192.168.113.0/33"));
        assertFalse(IpUtil.isValidCidr("192.168.113.0/-1"));
        assertFalse(IpUtil.isValidCidr("192.168.113.0/"));
        assertFalse(IpUtil.isValidCidr("999.1.1.1/24"));
        assertFalse(IpUtil.isValidCidr("192.168.113/24"));
        assertFalse(IpUtil.isValidCidr("abc"));
        assertFalse(IpUtil.isValidCidr("192.168.113.0/abc"));
        assertFalse(IpUtil.isValidCidr("192.168.113.0/24/8"));
        assertFalse(IpUtil.isValidCidr("::1/128"));
        assertFalse(IpUtil.isValidCidr(null));
        assertFalse(IpUtil.isValidCidr(""));
    }

    @Test
    void validateRangesThrowsOnFirstBadToken() {
        IpUtil.validateRanges("192.168.113.0/24,10.0.0.0/8");
        IpUtil.validateRanges(null);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> IpUtil.validateRanges("192.168.113.0/24,999.1.1.1/8"));
        assertTrue(ex.getMessage().contains("999.1.1.1/8"));
        assertThrows(IllegalArgumentException.class, () -> IpUtil.validateRanges("10.0.0.0/33"));
    }

    @Test
    void invalidIpv4Rejected() {
        assertFalse(IpUtil.isValidIpv4("1.2.3"));
        assertFalse(IpUtil.isValidIpv4("1.2.3.4.5"));
        assertFalse(IpUtil.isValidIpv4("256.1.1.1"));
        assertFalse(IpUtil.isValidIpv4("1.2.3.-1"));
        assertFalse(IpUtil.isValidIpv4("1.2.3.a"));
        assertFalse(IpUtil.isValidIpv4("1.2.3."));
        assertFalse(IpUtil.isValidIpv4(""));
        assertFalse(IpUtil.isValidIpv4(null));
        assertFalse(IpUtil.isValidIpv4("2001:db8::1"));
        assertThrows(IllegalArgumentException.class, () -> IpUtil.ipv4ToLong("256.1.1.1"));
        // 非法 IP 匹配任何网段都为 false
        assertFalse(IpUtil.matches("not-an-ip", "0.0.0.0/0"));
        assertFalse(IpUtil.matches("192.168.113.50", "bad-cidr"));
    }
}