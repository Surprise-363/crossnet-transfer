package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 正则在线测试：样例文本只在服务端内存中匹配，不落库、不回显。 */
public record DlpTestRequest(
        @NotBlank(message = "正则表达式不能为空")
        @Size(max = 500, message = "正则表达式不能超过 500 个字符")
        String pattern,
        @NotNull(message = "样例文本不能为空")
        @Size(max = 20000, message = "样例文本不能超过 20000 个字符")
        String sample) {
}