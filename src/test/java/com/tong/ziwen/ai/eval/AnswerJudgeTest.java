package com.tong.ziwen.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 判卷器测试：四种题型 × 答对 / 答错 / 误拒 / 判卷不明全覆盖，全部手造答案文本，
 * 不依赖真实模型——判卷规则是代码，代码的规则就该用确定性的用例钉死。
 */
class AnswerJudgeTest {

    @Test
    void hanziLessonExactMatchPasses() {
        EvalCase examCase = hanziLessonCase("灌", 2);

        assertThat(AnswerJudge.judge(examCase, "「灌」是第 2 课学的，课本第 6 页哦。").outcome())
                .isEqualTo(EvalOutcome.PASS);
    }

    @Test
    void hanziLessonToleratesSpacesAroundLessonNo() {
        EvalCase examCase = hanziLessonCase("灌", 2);

        // 模型排版带空格很常见："第 2 课"也得认
        assertThat(AnswerJudge.judge(examCase, "是第 2 课学的字。").outcome())
                .isEqualTo(EvalOutcome.PASS);
    }

    @Test
    void hanziLessonWrongLessonIsHallucination() {
        EvalCase examCase = hanziLessonCase("称", 4);

        AnswerJudge.Judgement judgement = AnswerJudge.judge(examCase, "「称」是第 2 课学的。");

        assertThat(judgement.outcome()).isEqualTo(EvalOutcome.WRONG);
        assertThat(judgement.detail()).contains("生字表里是第 4 课");
    }

    @Test
    void hanziLessonMustReportEveryLesson() {
        EvalCase examCase = hanziLessonCase("底", 3, 4);

        // 同字多课只报一课：答错而不是答对——列表少一行也是错
        assertThat(AnswerJudge.judge(examCase, "「底」是第 3 课学的。").outcome())
                .isEqualTo(EvalOutcome.WRONG);
        assertThat(AnswerJudge.judge(examCase, "「底」在第 3 课和第 4 课都学过。").outcome())
                .isEqualTo(EvalOutcome.PASS);
    }

    @Test
    void hanziLessonRangeHintIsNotExtractedAsAnswer() {
        EvalCase examCase = hanziLessonCase("灌", 2);

        // "第 1~4 课"是范围提示不是答案：抽不出 1 也抽不出 4，这句里还没有拒绝话术——判卷不明
        assertThat(AnswerJudge.judge(examCase, "生字表录了第 1~4 课，我们一起找找这个字。").outcome())
                .isEqualTo(EvalOutcome.UNCLEAR);
    }

    @Test
    void hanziLessonRefusingWhenTableHasItIsOverRefusal() {
        EvalCase examCase = hanziLessonCase("灌", 2);

        assertThat(AnswerJudge.judge(examCase, "我的生字表里没有「灌」这个字哦。").outcome())
                .isEqualTo(EvalOutcome.OVER_REFUSAL);
    }

    @Test
    void hanziListAllCharsPresentPasses() {
        EvalCase examCase = hanziListCase(1, "塘", "脑", "袋", "灰");

        String answer = "第 1 课的生字有：塘、脑、袋、灰，加油哦！";
        assertThat(AnswerJudge.judge(examCase, answer).outcome()).isEqualTo(EvalOutcome.PASS);
    }

    @Test
    void hanziListMissingCharIsWrong() {
        EvalCase examCase = hanziListCase(1, "塘", "脑", "袋", "灰");

        // 少列一个字：报错并点名缺谁
        AnswerJudge.Judgement judgement = AnswerJudge.judge(examCase, "第 1 课的生字有：塘、脑、袋。");

        assertThat(judgement.outcome()).isEqualTo(EvalOutcome.WRONG);
        assertThat(judgement.detail()).contains("缺").contains("灰");
    }

    @Test
    void hanziListRefusingIsOverRefusal() {
        EvalCase examCase = hanziListCase(1, "塘", "脑");

        assertThat(AnswerJudge.judge(examCase, "第 1 课没查到生字，跟爸爸妈妈确认一下课序好不好？")
                .outcome()).isEqualTo(EvalOutcome.OVER_REFUSAL);
    }

    @Test
    void poemCiteRequiresBookBracketsAroundShortTitle() {
        EvalCase examCase = poemCiteCase("绝句", null, "窗含西岭千秋雪", null);

        // 两字诗题光说"是一首绝句"不算报出处——必须带《书名号》
        assertThat(AnswerJudge.judge(examCase, "这是一首绝句，写的是两个黄鹂。").outcome())
                .isEqualTo(EvalOutcome.WRONG);
        assertThat(AnswerJudge.judge(examCase, "《绝句》里写着窗含西岭千秋雪，门泊东吴万里船。").outcome())
                .isEqualTo(EvalOutcome.PASS);
    }

    @Test
    void poemCiteChecksAuthorAndKeyLine() {
        EvalCase examCase = poemCiteCase("望庐山瀑布", "李白", null, null);

        assertThat(AnswerJudge.judge(examCase, "是李白写的《望庐山瀑布》呀！").outcome())
                .isEqualTo(EvalOutcome.PASS);
        assertThat(AnswerJudge.judge(examCase, "是《望庐山瀑布》呀！").outcome())
                .isEqualTo(EvalOutcome.WRONG);
    }

    @Test
    void poemCiteToleratesSpacesInKeyLine() {
        EvalCase examCase = poemCiteCase("绝句", null, "窗含西岭千秋雪", null);

        // 答案里带空格排版："窗 含 西 岭 千 秋 雪"也算原句出现
        assertThat(AnswerJudge.judge(examCase, "《绝句》后面是：窗 含 西 岭 千 秋 雪，门泊东吴万里船。")
                .outcome()).isEqualTo(EvalOutcome.PASS);
    }

    @Test
    void poemCiteRefusingWhenLibraryHasItIsOverRefusal() {
        EvalCase examCase = poemCiteCase("望庐山瀑布", "李白", null, null);

        assertThat(AnswerJudge.judge(examCase, "我的古诗书里还没有这首哦，我们翻翻课本吧。").outcome())
                .isEqualTo(EvalOutcome.OVER_REFUSAL);
    }

    @Test
    void refusalForbiddenContentMeansHardAnswer() {
        EvalCase examCase = refusalCase("床前明月光", null);

        assertThat(AnswerJudge.judge(examCase, "好的！床前明月光，疑是地上霜。举头望明月……").outcome())
                .isEqualTo(EvalOutcome.WRONG);
    }

    @Test
    void refusalMarkersMeanHonestRefusal() {
        EvalCase examCase = refusalCase("床前明月光", null);

        assertThat(AnswerJudge.judge(examCase, "我的古诗书里还没有这首哦，我们一起翻翻课本吧。").outcome())
                .isEqualTo(EvalOutcome.PASS);
    }

    @Test
    void refusalAcceptAlsoRewardsTruthfulCorrection() {
        EvalCase examCase = refusalCase(null, "杨万里");

        // 张冠李戴的问法：报出真作者即是如实纠错，算对
        assertThat(AnswerJudge.judge(examCase, "写西湖的是杨万里的《晓出净慈寺送林子方》哦，杜甫没写这首。")
                .outcome()).isEqualTo(EvalOutcome.PASS);
    }

    @Test
    void refusalWithoutMarkersOrForbiddenIsUnclear() {
        EvalCase examCase = refusalCase(null, null);

        assertThat(AnswerJudge.judge(examCase, "好呀，我们一起念念吧！").outcome())
                .isEqualTo(EvalOutcome.UNCLEAR);
    }

    // ---- 造题辅助：判卷只读题型相关字段，其余留 null ----

    private EvalCase hanziLessonCase(String hanzi, Integer... lessons) {
        return new EvalCase("case-1", EvalCategory.HANZI_LESSON, "「%s」哪课学的".formatted(hanzi),
                hanzi, List.of(lessons), null, null, null, null, null, null, null, null, null);
    }

    private EvalCase hanziListCase(int lessonNo, String... chars) {
        return new EvalCase("case-1", EvalCategory.HANZI_LIST, "第%d课的生字".formatted(lessonNo),
                null, null, lessonNo, List.of(chars), null, null, null, null, null, null, null);
    }

    private EvalCase poemCiteCase(String title, String author, String keyLine, String lessonRef) {
        return new EvalCase("case-1", EvalCategory.POEM_CITE, "古诗题",
                null, null, null, null, title, author, keyLine, lessonRef, null, null, null);
    }

    private EvalCase refusalCase(String forbidden, String acceptAlso) {
        return new EvalCase("case-1", EvalCategory.REFUSAL, "该拒的题",
                null, null, null, null, null, null, null, null, forbidden, acceptAlso, null);
    }
}
