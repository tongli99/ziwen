package com.tong.ziwen.ai.model;

/**
 * 听写记录表的一行：词快照的 JSON 原样带出，编解码归业务层。
 */
public record DictationLogRow(
        long id,
        /** 听写时间（yyyy-MM-dd HH:mm:ss）。 */
        String startedAt,
        /** 课序；家长词表开场落 0。 */
        int lessonNo,
        /** 听写的词快照（JSON 数组，连拼音一起）。 */
        String words) {
}
