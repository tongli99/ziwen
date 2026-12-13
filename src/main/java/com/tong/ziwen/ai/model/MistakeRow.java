package com.tong.ziwen.ai.model;

/**
 * 错词表的一行：列原样带出。
 */
public record MistakeRow(
        /** 判错的词：按课听字是单字，家长词表开场可能是词语。 */
        String hanzi,
        /** 拼音；家长词表的词没补上时落空串占位。 */
        String pinyin,
        /** 课序；家长词表开场落 0。 */
        int lessonNo,
        /** 判错累计次数。 */
        int wrongCount,
        /** 最近一次写错的时间（yyyy-MM-dd HH:mm:ss）。 */
        String lastWrongAt) {
}
