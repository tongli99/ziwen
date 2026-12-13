package com.tong.ziwen.ai.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/**
 * 错词表的表访问层（v0.6.3 起）：dictation_mistake 的模板 SQL。
 * 本类只管行怎么落、怎么查、怎么删。
 */
@Repository
@RequiredArgsConstructor
public class MistakeRepository {

    /**
     * 时间列格式：与 datetime('now') 同形。写入全走 Java 这只本地钟、这
     * 同一个格式——datetime('now') 是 UTC 钟，两只钟混用会把日期算错时差；
     * 同一列内格式一致，按字符串排序即按时间排序。
     */
    public static final DateTimeFormatter COLUMN_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 入册或刷时间，一条 upsert 收口：主键撞上（在册）只加错次、刷最近错的列。 */
    private static final String UPSERT_WRONG = """
            INSERT INTO dictation_mistake
                (child_id, hanzi, pinyin, lesson_no, wrong_count, last_wrong_at)
            VALUES (?, ?, ?, ?, 1, ?)
            ON CONFLICT(child_id, hanzi) DO UPDATE SET
                wrong_count = wrong_count + 1,
                last_wrong_at = excluded.last_wrong_at""";

    /** 最近错的排最前：家长看本子时最先看到刚错的词。 */
    private static final String FIND_ALL = """
            SELECT hanzi, pinyin, lesson_no, wrong_count, last_wrong_at
            FROM dictation_mistake WHERE child_id = ? ORDER BY last_wrong_at DESC, hanzi""";

    private static final String DELETE_ONE =
            "DELETE FROM dictation_mistake WHERE child_id = ? AND hanzi = ?";

    private static final String DELETE_BY_CHILD =
            "DELETE FROM dictation_mistake WHERE child_id = ?";

    private static final RowMapper<MistakeRow> ROW_MAPPER = (resultSet, rowNumber) -> new MistakeRow(
            resultSet.getString("hanzi"),
            resultSet.getString("pinyin"),
            resultSet.getInt("lesson_no"),
            resultSet.getInt("wrong_count"),
            resultSet.getString("last_wrong_at"));

    private final JdbcTemplate jdbcTemplate;

    /**
     * 入册或在册刷时间：时间列的值由调用方按业务规则算好传入，
     * 入列前用 {@link #COLUMN_TIME} 格式化。
     */
    public void upsert(long childId, String hanzi, String pinyin, int lessonNo,
            LocalDateTime lastWrongAt) {
        jdbcTemplate.update(UPSERT_WRONG, childId, hanzi, pinyin, lessonNo,
                COLUMN_TIME.format(lastWrongAt));
    }

    /** 一个娃的全部错词行，最近错的排最前。 */
    public List<MistakeRow> findAll(long childId) {
        return jdbcTemplate.query(FIND_ALL, ROW_MAPPER, childId);
    }

    /** 按词删一行（判对出本 / 家长移出），返回影响行数（0 即不在册）。 */
    public int delete(long childId, String hanzi) {
        return jdbcTemplate.update(DELETE_ONE, childId, hanzi);
    }

    /** 删娃时的级联清理：错词行挂在娃名下，娃档案没了，本子一并清掉。 */
    public void deleteByChild(long childId) {
        jdbcTemplate.update(DELETE_BY_CHILD, childId);
    }
}
