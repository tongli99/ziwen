package com.tong.ziwen.ai.dto;

import java.util.List;

/**
 * 听写记录（v0.6.3 起）：。
 *
 * <p>听写词快照</p>
 */
public record DictationLogEntry(
        long id,
        /** 听写时间（yyyy-MM-dd HH:mm:ss）。 */
        String startedAt,
        /** 课序；家长词表开场落 0。 */
        int lessonNo,
        /** 听写的词快照 */
        List<DictationWord> words) {
}
