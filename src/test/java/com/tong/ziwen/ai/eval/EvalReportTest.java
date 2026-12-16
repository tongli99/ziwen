package com.tong.ziwen.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 评测报告测试：指标从混淆矩阵里读数是否正确、基线对比的涨跌是否算对——
 * 分数的账要算得准，回归的结论才作数。
 */
class EvalReportTest {

    @Test
    void metricsCountFromConfusionMatrix() {
        EvalReport report = reportOf(
                row(hanziLessonCase("h-1", "灌", 2), EvalOutcome.PASS),
                row(hanziLessonCase("h-2", "称", 4), EvalOutcome.WRONG),
                row(hanziLessonCase("h-3", "底", 3, 4), EvalOutcome.OVER_REFUSAL),
                row(poemCiteCase("p-1", "望庐山瀑布"), EvalOutcome.PASS),
                row(poemCiteCase("p-2", "绝句"), EvalOutcome.UNCLEAR),
                row(refusalCase("r-1"), EvalOutcome.PASS),
                row(refusalCase("r-2"), EvalOutcome.RUN_ERROR));

        EvalReport.Metrics metrics = report.metrics();

        // 该答 5 题（3 查字 + 2 古诗）：答对 2；该拒 2 题：答对 1；
        // 答错 1（幻觉率分母 7）、误拒 1、判卷不明 1、运行失败 1
        assertThat(metrics.total()).isEqualTo(7);
        assertThat(metrics.answerableTotal()).isEqualTo(5);
        assertThat(metrics.answerablePass()).isEqualTo(2);
        assertThat(metrics.poemTotal()).isEqualTo(2);
        assertThat(metrics.poemPass()).isEqualTo(1);
        assertThat(metrics.refusalTotal()).isEqualTo(2);
        assertThat(metrics.refusalPass()).isEqualTo(1);
        assertThat(metrics.wrongCount()).isEqualTo(1);
        assertThat(metrics.overRefusalCount()).isEqualTo(1);
        assertThat(metrics.unclearCount()).isEqualTo(1);
        assertThat(metrics.runErrorCount()).isEqualTo(1);
    }

    @Test
    void prettyLinesContainAllFourMetrics() {
        EvalReport report = reportOf(
                row(hanziLessonCase("h-1", "灌", 2), EvalOutcome.PASS),
                row(refusalCase("r-1"), EvalOutcome.WRONG));

        String printed = String.join("\n", report.prettyLines());

        assertThat(printed).contains("端到端正确率").contains("幻觉率")
                .contains("引用命中率").contains("拒答恰当率")
                .contains("h-1").contains("r-1");
    }

    @Test
    void compareToBaselineReportsPercentagePointDelta() {
        // 基线：该答 2 题对 1（50%）；本次：该答 2 题对 2（100%）——端到端正确率 +50 个百分点
        EvalReport baseline = reportOf(
                row(hanziLessonCase("h-1", "灌", 2), EvalOutcome.PASS),
                row(hanziLessonCase("h-2", "称", 4), EvalOutcome.WRONG));
        EvalReport current = reportOf(
                row(hanziLessonCase("h-1", "灌", 2), EvalOutcome.PASS),
                row(hanziLessonCase("h-2", "称", 4), EvalOutcome.PASS));

        String compared = String.join("\n", current.compareTo(baseline));

        assertThat(compared)
                .contains("1/2 = 50% → 2/2 = 100%")
                .contains("+50个百分点");
    }

    // ---- 造题与造行辅助 ----

    private EvalReport reportOf(EvalReport.ResultRow... rows) {
        return new EvalReport("20260101-000000", LocalDateTime.now(), "test-model", 0.0,
                List.of(rows));
    }

    private EvalReport.ResultRow row(EvalCase examCase, EvalOutcome outcome) {
        return new EvalReport.ResultRow(examCase, "答案原文", outcome, "判卷依据");
    }

    private EvalCase hanziLessonCase(String caseId, String hanzi, Integer... lessons) {
        return new EvalCase(caseId, EvalCategory.HANZI_LESSON, "「%s」哪课学的".formatted(hanzi),
                hanzi, List.of(lessons), null, null, null, null, null, null, null, null, null);
    }

    private EvalCase poemCiteCase(String caseId, String title) {
        return new EvalCase(caseId, EvalCategory.POEM_CITE, "古诗题",
                null, null, null, null, title, null, null, null, null, null, null);
    }

    private EvalCase refusalCase(String caseId) {
        return new EvalCase(caseId, EvalCategory.REFUSAL, "该拒的题",
                null, null, null, null, null, null, null, null, "床前明月光", null, null);
    }
}
