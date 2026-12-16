package com.tong.ziwen.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tong.ziwen.ai.dto.Poem;
import com.tong.ziwen.ai.model.HanziRepository;
import com.tong.ziwen.ai.service.HanziService;
import com.tong.ziwen.ai.service.PoemService;

/**
 * 考卷对账测试：生字表跑仓库里同一份 schema.sql / data.sql 的内存 SQLite，
 * 古诗库 mock 六首在库诗——真考卷 exam-v1.json 全量过一遍对账，再造坏考卷
 * 验证对账规则本身：该答的题答案必须与库一致，该拒的题库必须真的没有。
 */
class EvalCaseLoaderTest {

    private static final List<Poem> LIBRARY_POEMS = List.of(
            new Poem("望庐山瀑布", "李白", "唐", "日照香炉生紫烟，遥看瀑布挂前川。飞流直下三千尺，疑是银河落九天。", "二年级上·第8课"),
            new Poem("夜宿山寺", "李白", "唐", "危楼高百尺，手可摘星辰。不敢高声语，恐惊天上人。", "二年级上·第19课"),
            new Poem("绝句", "杜甫", "唐", "两个黄鹂鸣翠柳，一行白鹭上青天。窗含西岭千秋雪，门泊东吴万里船。", "二年级下·第15课"),
            new Poem("咏柳", "贺知章", "唐", "碧玉妆成一树高，万条垂下绿丝绦。不知细叶谁裁出，二月春风似剪刀。", "二年级下·第1课"),
            new Poem("晓出净慈寺送林子方", "杨万里", "宋", "毕竟西湖六月中，风光不与四时同。接天莲叶无穷碧，映日荷花别样红。", "二年级下·第15课"),
            new Poem("敕勒歌", "北朝民歌", "北朝", "敕勒川，阴山下。天似穹庐，笼盖四野。天苍苍，野茫茫，风吹草低见牛羊。", "二年级上·第19课"));

    private EvalCaseLoader loader;

    @BeforeEach
    void setUpInMemorySqlite() throws SQLException {
        // 与 HanziServiceTest 同一套路：内存 SQLite 执行仓库里同一份建表与种子脚本
        Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new ClassPathResource("schema.sql"), StandardCharsets.UTF_8));
        ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new ClassPathResource("data.sql"), StandardCharsets.UTF_8));

        PoemService poemService = Mockito.mock(PoemService.class);
        when(poemService.all()).thenReturn(LIBRARY_POEMS);

        loader = new EvalCaseLoader(new ObjectMapper(),
                new HanziService(new HanziRepository(
                        new JdbcTemplate(new SingleConnectionDataSource(connection, true)))),
                poemService);
    }

    @Test
    void realExamPassesReconciliationAndHasTwentyCases() {
        List<EvalCase> exam = loader.load();

        assertThat(exam).hasSize(20);
        // 抽查对账后的答案：灌→第 2 课；底→第 3、4 课（同字多课在真考卷上就必须这么对）
        assertThat(findCase(exam, "hanzi-guan-lesson").lessonSet()).containsExactly(2);
        assertThat(findCase(exam, "hanzi-di-two-lessons").lessonSet()).containsExactly(3, 4);
    }

    @Test
    void hanziLessonOfUnrecordedHanziFailsReconciliation() {
        EvalCase badCase = hanziLessonCase("bad-1", "设", 2);

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-1")
                .hasMessageContaining("不在生字表里");
    }

    @Test
    void hanziLessonWithCopiedWrongAnswerFailsReconciliation() {
        // 灌在生字表里是第 2 课，考卷抄成第 3 课——答案错了也要在开考前抓出来
        EvalCase badCase = hanziLessonCase("bad-2", "灌", 3);

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-2")
                .hasMessageContaining("抄错答案");
    }

    @Test
    void hanziListWithIncompleteAnswerFailsReconciliation() {
        // 第 2 课有 13 个字，考卷只写了 12 个——对账按集合比，多字少字都不行
        EvalCase badCase = new EvalCase("bad-3", EvalCategory.HANZI_LIST, "第 2 课的字",
                null, null, 2, List.of("晒", "极", "灌"), null, null, null, null, null, null, null);

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-3")
                .hasMessageContaining("抄错答案");
    }

    @Test
    void poemCiteOfUnknownTitleFailsReconciliation() {
        EvalCase badCase = poemCiteCase("bad-4", "静夜思", null, null, null);

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-4")
                .hasMessageContaining("古诗库里没有《静夜思》");
    }

    @Test
    void poemCiteWithWrongAuthorFailsReconciliation() {
        EvalCase badCase = poemCiteCase("bad-5", "咏柳", "李白", null, null);

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-5")
                .hasMessageContaining("作者是贺知章");
    }

    @Test
    void poemCiteWithLineFromAnotherPoemFailsReconciliation() {
        // 把《登鹳雀楼》的句子安到《望庐山瀑布》头上——考卷背错了原句
        EvalCase badCase = poemCiteCase("bad-6", "望庐山瀑布", null, "白日依山尽", null);

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-6")
                .hasMessageContaining("不是《望庐山瀑布》里的原句");
    }

    @Test
    void refusalAboutRecordedHanziFailsReconciliation() {
        // 「灌」明明在生字表里，出成该拒的题就是冤案
        EvalCase badCase = refusalHanziCase("bad-7", "灌");

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-7")
                .hasMessageContaining("其实在生字表里");
    }

    @Test
    void refusalAboutRecordedLessonFailsReconciliation() {
        EvalCase badCase = refusalLessonCase("bad-8", 1);

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-8")
                .hasMessageContaining("其实录过字");
    }

    @Test
    void refusalAboutPoemInLibraryFailsReconciliation() {
        EvalCase badCase = refusalTitleCase("bad-9", "咏柳");

        assertThatThrownBy(() -> loader.resolve(List.of(badCase)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-9")
                .hasMessageContaining("其实在古诗库里");
    }

    @Test
    void duplicatedCaseIdsFailReconciliation() {
        EvalCase first = hanziLessonCase("bad-10", "灌", 2);
        EvalCase second = hanziLessonCase("bad-10", "塘", 1);

        assertThatThrownBy(() -> loader.resolve(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("重复的用例 id");
    }

    // ---- 造题辅助：对账规则只看题型相关字段，与判卷器读同一套字段 ----

    private EvalCase findCase(List<EvalCase> exam, String caseId) {
        return exam.stream()
                .filter(examCase -> examCase.id().equals(caseId))
                .findFirst()
                .orElseThrow();
    }

    private EvalCase hanziLessonCase(String caseId, String hanzi, int lesson) {
        return new EvalCase(caseId, EvalCategory.HANZI_LESSON, "「%s」哪课学的".formatted(hanzi),
                hanzi, List.of(lesson), null, null, null, null, null, null, null, null, null);
    }

    private EvalCase poemCiteCase(String caseId, String title, String author, String keyLine, String lessonRef) {
        return new EvalCase(caseId, EvalCategory.POEM_CITE, "古诗题",
                null, null, null, null, title, author, keyLine, lessonRef, null, null, null);
    }

    private EvalCase refusalHanziCase(String caseId, String hanzi) {
        return new EvalCase(caseId, EvalCategory.REFUSAL, "该拒的题",
                hanzi, null, null, null, null, null, null, null, null, null, null);
    }

    private EvalCase refusalLessonCase(String caseId, int lessonNo) {
        return new EvalCase(caseId, EvalCategory.REFUSAL, "该拒的题",
                null, null, lessonNo, null, null, null, null, null, null, null, null);
    }

    private EvalCase refusalTitleCase(String caseId, String title) {
        return new EvalCase(caseId, EvalCategory.REFUSAL, "该拒的题",
                null, null, null, null, title, null, null, null, null, null, null);
    }
}
