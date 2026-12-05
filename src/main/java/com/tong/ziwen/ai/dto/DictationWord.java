package com.tong.ziwen.ai.dto;

import jakarta.validation.constraints.Size;

/**
 * 听写的一个条目：一个字（按课听字）或一个词。
 */
public record DictationWord(
        @Size(max = 8, message = "单个词最多 8 个字，检查一下是不是把整段话粘进来了") String text,
        String pinyin) {
}
