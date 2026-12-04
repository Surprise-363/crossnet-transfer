package com.crossnet.transfer.security;

import java.util.Arrays;
import java.util.List;

/**
 * IPv4 CIDR 解析与匹配工具（单一职责，仅处理网段）。
 * 支持 "a.b.c.d" 与 "a.b.c.d/prefix" 两种写法；裸 IP 视为 /32。
 * 区域 IP 段允许重叠：一个 IP 可命中多个 CIDR，由调用方决定归属。
 */
public final class IpUtil {

    private IpUtil() {
    }

    /** 将点分十进制 IPv4 转为无符号 32 位整数（long 承载）；非法格式抛 IllegalArgumentException。 */
    public static long ipv4ToLong(String ip) {
        if (ip == null) {
            throw new IllegalArgumentException("IP 为空");
        }
        String[] parts = ip.trim().split("\\.", -1);
        if (parts.length != 4) {
            throw new IllegalArgumentException("非法 IPv4：" + ip);
        }
        long result = 0;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                throw new IllegalArgumentException("非法 IPv4：" + ip);
            }
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') {
                    throw new IllegalArgumentException("非法 IPv4：" + ip);
                }
            }
            int value = Integer.parseInt(part);
            if (value > 255) {
                throw new IllegalArgumentException("非法 IPv4：" + ip);
            }
            result = (result << 8) | value;
        }
        return result;
    }

    public static boolean isValidIpv4(String ip) {
        try {
            ipv4ToLong(ip);
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /** 解析 CIDR，返回 {network, mask}；非法返回 null。 */
    private static long[] parseCidr(String cidr) {
        if (cidr == null) {
            return null;
        }
        String trimmed = cidr.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String ipPart = trimmed;
        int prefix = 32;
        int slash = trimmed.indexOf('/');
        if (slash >= 0) {
            ipPart = trimmed.substring(0, slash);
            String prefixStr = trimmed.substring(slash + 1);
            if (prefixStr.isEmpty() || prefixStr.indexOf('/') >= 0) {
                return null;
            }
            for (int i = 0; i < prefixStr.length(); i++) {
                char c = prefixStr.charAt(i);
                if (c < '0' || c > '9') {
                    return null;
                }
            }
            try {
                prefix = Integer.parseInt(prefixStr);
            } catch (NumberFormatException ex) {
                return null;
            }
            if (prefix < 0 || prefix > 32) {
                return null;
            }
        }
        long ip;
        try {
            ip = ipv4ToLong(ipPart);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        return new long[]{ip & mask, mask};
    }

    public static boolean isValidCidr(String cidr) {
        return parseCidr(cidr) != null;
    }

    /** IP 是否落在单个 CIDR 内；任一非法返回 false。 */
    public static boolean matches(String ip, String cidr) {
        long[] network = parseCidr(cidr);
        if (network == null) {
            return false;
        }
        long address;
        try {
            address = ipv4ToLong(ip);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        return (address & network[1]) == network[0];
    }

    /** 拆分逗号/分号/空白（含换行）分隔的多网段文本为去空 token 列表。 */
    public static List<String> splitRanges(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.split("[,;\\s]+"))
                .map(String::trim)
                .filter(token -> !token.isEmpty())
                .toList();
    }

    /** 校验多网段文本，每个 token 必须是合法 CIDR，否则抛 IllegalArgumentException。 */
    public static void validateRanges(String text) {
        for (String token : splitRanges(text)) {
            if (!isValidCidr(token)) {
                throw new IllegalArgumentException("非法 CIDR：" + token);
            }
        }
    }

    /** IP 是否命中多网段文本中的任意一个 CIDR。 */
    public static boolean matchesAny(String ip, String rangesText) {
        if (ip == null || ip.isBlank()) {
            return false;
        }
        return splitRanges(rangesText).stream().anyMatch(cidr -> matches(ip, cidr));
    }
}