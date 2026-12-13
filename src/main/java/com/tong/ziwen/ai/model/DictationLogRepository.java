package com.tong.ziwen.ai.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/**
 * 听写记录表的表访问层（v0.6.3 起）：dictation_log 的模板 SQL。词快照的
 * JSON 编解码在业务层，本类只管行怎么落、怎么查、怎么删。
 */
@Repository
@RequiredArgsConstructor
public class DictationLogRepository {

    /**
     * 时间列格式：与 datetime('now') 同形，全走 Java 这只本地钟、这同一个
     * 格式——datetime('now') 是 UTC 钟，两只钟混用会把日期算错时差；同一
     * 列内格式一致，按字符串排序即按时间排序。错词本的时间列也用它。
     */
    public static final DateTimeFormatter COLUMN_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final String INSERT = """
            INSERT INTO dictation_log (child_id, started_at, lesson_no, words)
            VALUES (?, ?, ?, ?)""";

    /** 最近开的排最前：家长先看到今天听的那场。 */
    private static final String FIND_ALL = """
            SELECT id, started_at, lesson_no, words
            FROM dictation_log WHERE child_id = ? ORDER BY started_at DESC, id DESC""";

    private static final String DELETE_BY_CHILD =
            "DELETE FROM dictation_log WHERE child_id = ?";

    private static final RowMapper<DictationLogRow> ROW_MAPPER = (resultSet, rowNumber) ->
            new DictationLogRow(
                    resultSet.getLong("id"),
                    resultSet.getString("started_at"),
                    resultSet.getInt("lesson_no"),
                    resultSet.getString("words"));

    private final JdbcTemplate jdbcTemplate;

    /** 开场成功后记一条快照：词的 JSON 由调用方编好传入。 */
    public void insert(long childId, int lessonNo, String wordsJson) {
        jdbcTemplate.update(INSERT, childId,
                COLUMN_TIME.format(LocalDateTime.now()), lessonNo, wordsJson);
    }

    /** 一个娃的全部听写记录，最近开的排最前。 */
    public List<DictationLogRow> findAll(long childId) {
        return jdbcTemplate.query(FIND_ALL, ROW_MAPPER, childId);
    }

    /** 删娃时的级联清理：听写记录挂在娃名下，娃档案没了，记录一并清掉。 */
    public void deleteByChild(long childId) {
        jdbcTemplate.update(DELETE_BY_CHILD, childId);
    }
}
