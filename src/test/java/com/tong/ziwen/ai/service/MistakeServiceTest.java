package com.tong.ziwen.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.MistakeEntry;
import com.tong.ziwen.ai.model.MistakeRepository;
import com.tong.ziwen.common.exception.BizException;

/**
 * 错词本测试：跑在内存 SQLite 上，执行仓库里同一份 schema.sql。
 *
 * <p>主题是"本子只记错，不排程"：判错入册刷时间、在册判对出本、
 * 家长移出；外加家长词表词语的占位值、最近错排序、娃维度的隔离
 * 与删娃级联。排序没法等服务把时间走过去——直写一条过去的
 * last_wrong_at 模拟"前几天错的"，本子只认列里的字符串。</p>
 */
class MistakeServiceTest {

    private static final long CHILD = 1L;

    private JdbcTemplate jdbcTemplate;
    private MistakeRepository mistakeRepository;
    private MistakeService mistakeService;

    @BeforeEach
    void setUpInMemorySqlite() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new ClassPathResource("schema.sql"), StandardCharsets.UTF_8));
        jdbcTemplate = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        mistakeRepository = new MistakeRepository(jdbcTemplate);
        mistakeService = new MistakeService(mistakeRepository);
    }

    @Test
    void recordWrongBooksWordWithLastWrongTime() {
        mistakeService.recordWrong(CHILD, new DictationWord("太阳", "tài yáng"), 2);

        MistakeEntry entry = onlyEntry();
        assertThat(entry.hanzi()).isEqualTo("太阳");
        assertThat(entry.pinyin()).isEqualTo("tài yáng");
        assertThat(entry.lessonNo()).isEqualTo(2);
        assertThat(entry.wrongCount()).isEqualTo(1);
        assertThat(entry.lastWrongAt()).startsWith(LocalDate.now().toString());
    }

    @Test
    void recordWrongStoresPlaceholdersForWordlistWords() {
        // 家长词表的词语可能没拼音：空串与课序 0 两个占位值进 NOT NULL 列
        mistakeService.recordWrong(CHILD, new DictationWord("太阳", null), 0);

        MistakeEntry entry = onlyEntry();
        assertThat(entry.pinyin()).isEmpty();
        assertThat(entry.lessonNo()).isZero();
    }

    @Test
    void recordWrongAgainRefreshesTimeAndAccumulatesCount() {
        mistakeService.recordWrong(CHILD, new DictationWord("太阳", null), 0);
        // 直写一条过去的时间模拟"前几天错的"：再判一次错，时间要刷成今天
        jdbcTemplate.update(
                "UPDATE dictation_mistake SET last_wrong_at = ? WHERE hanzi = '太阳'",
                LocalDate.now().minusDays(3) + " 00:00:00");

        mistakeService.recordWrong(CHILD, new DictationWord("太阳", null), 0);

        MistakeEntry entry = onlyEntry();
        assertThat(entry.wrongCount()).isEqualTo(2);
        assertThat(entry.lastWrongAt()).startsWith(LocalDate.now().toString());
    }

    @Test
    void correctAnswerUnbooksAndSkipsUnbookedWord() {
        // 在册的记一次对即出本：刚考对了就是过关证据
        mistakeService.recordWrong(CHILD, new DictationWord("太阳", null), 0);
        mistakeService.removeIfBooked(CHILD, "太阳");

        assertThat(mistakeService.list(CHILD)).isEmpty();

        // 不在册的记对是常态：删 0 行，等于不动
        mistakeService.removeIfBooked(CHILD, "月亮");

        assertThat(mistakeService.list(CHILD)).isEmpty();
    }

    @Test
    void listPutsMostRecentlyWrongFirst() {
        mistakeService.recordWrong(CHILD, new DictationWord("乙", null), 0);
        mistakeService.recordWrong(CHILD, new DictationWord("甲", null), 0);
        // 直写一条过去的时间：乙是前几天错的，甲是今天刚错的
        jdbcTemplate.update(
                "UPDATE dictation_mistake SET last_wrong_at = ? WHERE hanzi = '乙'",
                LocalDate.now().minusDays(2) + " 00:00:00");

        List<MistakeEntry> entries = mistakeService.list(CHILD);

        // 最近错的排最前：家长看本子时最先看到刚错的词
        assertThat(entries).extracting(MistakeEntry::hanzi).containsExactly("甲", "乙");
    }

    @Test
    void removeDeletesEntryAndRejectsUnknownWord() {
        mistakeService.recordWrong(CHILD, new DictationWord("太阳", null), 0);
        mistakeService.remove(CHILD, "太阳");

        assertThat(mistakeService.list(CHILD)).isEmpty();
        assertThatThrownBy(() -> mistakeService.remove(CHILD, "太阳"))
                .isInstanceOf(BizException.class)
                .hasMessage("错词本里没有这个词");
    }

    @Test
    void bookIsScopedPerChildAndCascadeCleansOnlyThatBook() {
        mistakeService.recordWrong(1L, new DictationWord("太阳", null), 0);
        mistakeService.recordWrong(2L, new DictationWord("月亮", null), 0);

        // 娃维度的隔离：一个娃一本，互不串号
        assertThat(mistakeService.list(1L)).extracting(MistakeEntry::hanzi)
                .containsExactly("太阳");

        // 级联清理在 model 层；生产链路由 UserService.deleteChild 的事务调它
        mistakeRepository.deleteByChild(1L);

        assertThat(mistakeService.list(1L)).isEmpty();
        assertThat(mistakeService.list(2L)).extracting(MistakeEntry::hanzi)
                .containsExactly("月亮");   // 别的娃的本子一行不少
    }

    private MistakeEntry onlyEntry() {
        List<MistakeEntry> entries = mistakeService.list(CHILD);
        assertThat(entries).hasSize(1);
        return entries.get(0);
    }
}
