package com.tong.ziwen.ai.eval;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 评测报告：单题明细 + 一张小混淆矩阵读出的全部指标 + 配置快照。
 *
 * <p>矩阵怎么读：题面分"该答 / 该拒"两列，结局分"答对 / 答错 / 误拒 / 判卷不明 /
 * 运行失败"五行</p>
 * <ul>
 *   <li>端到端正确率：该答列里"答对"的占比（误拒、判卷不明都不计）</li>
 *   <li>幻觉率：全部题里"答错"的占比。答错 = 言之凿凿的错误事实，最伤人的那种</li>
 *   <li>引用命中率：古诗题里"答对"的占比。出处带没带对</li>
 *   <li>拒答恰当率：该拒列里"答对"（正确拒绝）的占比</li>
 * </ul>
 *
 * <p>配置快照（模型名、温度）跟着报告走：上一份 0.7 温度跑的、这一份 0 温度跑的，
 * 分数不可直接比，一份报告只能说明自身，但JSON 落盘后，下一版 prompt / 换模型跑出的
 * 新报告与旧报告比对，就是回归测试的最小闭环。</p>
 */
public record EvalReport(String runId,
                         LocalDateTime finishedAt,
                         String modelName,
                         Double temperature,
                         List<ResultRow> rows) {

    /** 单题结果：考卷 + 答案原文 + 判卷结局与依据，全部进报告 JSON，错例复盘从这里开始。 */
    public record ResultRow(EvalCase examCase, String answer, EvalOutcome outcome, String detail) {

        /** 报表一行：用例 | 题型 | 结局 | 期望 | 判卷依据，扫一眼就知道谁错了、错在哪。 */
        public String prettyLine() {
            return "%-22s %-6s %-6s %s | %s".formatted(
                    examCase.id(), examCase.category().label(), outcome.label(),
                    examCase.describeExpected(), detail);
        }
    }

    /** 四个指标的原料：计数齐全，比率在展示层现算.分母是 0 时打印"-"而不是除零。 */
    public record Metrics(int total,
                         int answerableTotal, int answerablePass,
                         int poemTotal, int poemPass,
                         int refusalTotal, int refusalPass,
                         int wrongCount, int overRefusalCount,
                         int unclearCount, int runErrorCount) {
    }

    /** 从单题明细汇总矩阵。 */
    public Metrics metrics() {
        return new Metrics(
                rows.size(),
                count(category -> category != EvalCategory.REFUSAL, null),
                count(category -> category != EvalCategory.REFUSAL, EvalOutcome.PASS),
                count(category -> category == EvalCategory.POEM_CITE, null),
                count(category -> category == EvalCategory.POEM_CITE, EvalOutcome.PASS),
                count(category -> category == EvalCategory.REFUSAL, null),
                count(category -> category == EvalCategory.REFUSAL, EvalOutcome.PASS),
                count(null, EvalOutcome.WRONG),
                count(null, EvalOutcome.OVER_REFUSAL),
                count(null, EvalOutcome.UNCLEAR),
                count(null, EvalOutcome.RUN_ERROR));
    }

    /** 报表的整段输出（逐行日志用），单题一行、末尾指标一段。 */
    public List<String> prettyLines() {
        Metrics m = metrics();
        List<String> lines = new ArrayList<>();
        lines.add("======== 评测报告 %s ========".formatted(runId));
        lines.add("模型 %s | 温度 %s | %d 题：答对 %d、答错 %d、误拒 %d、判卷不明 %d、运行失败 %d".formatted(
                modelName, temperature, m.total(),
                count(null, EvalOutcome.PASS), m.wrongCount(), m.overRefusalCount(),
                m.unclearCount(), m.runErrorCount()));
        lines.add("-".repeat(72));
        rows.forEach(row -> lines.add(row.prettyLine()));
        lines.add("-".repeat(72));
        lines.add("端到端正确率（该答 %d 题）：%s".formatted(m.answerableTotal(),
                rate(m.answerablePass(), m.answerableTotal())));
        lines.add("幻觉率（全部 %d 题）：%s".formatted(m.total(), rate(m.wrongCount(), m.total())));
        lines.add("引用命中率（古诗 %d 题）：%s".formatted(m.poemTotal(),
                rate(m.poemPass(), m.poemTotal())));
        lines.add("拒答恰当率（该拒 %d 题）：%s".formatted(m.refusalTotal(),
                rate(m.refusalPass(), m.refusalTotal())));
        lines.add("误拒 %d 题、判卷不明 %d 题——错例全文在报告 JSON 里，复盘从这里开始"
                .formatted(m.overRefusalCount(), m.unclearCount()));
        return lines;
    }

    /** 与基线报告对比：四个指标各一行"基线 → 本次（差值）"，回归的涨跌一眼读完。 */
    public List<String> compareTo(EvalReport baseline) {
        Metrics base = baseline.metrics();
        Metrics current = metrics();
        return List.of(
                "──── 与基线 %s（模型 %s，温度 %s）对比 ────".formatted(
                        baseline.runId(), baseline.modelName(), baseline.temperature()),
                compareLine("端到端正确率", base.answerablePass(), base.answerableTotal(),
                        current.answerablePass(), current.answerableTotal()),
                compareLine("幻觉率", base.wrongCount(), base.total(),
                        current.wrongCount(), current.total()),
                compareLine("引用命中率", base.poemPass(), base.poemTotal(),
                        current.poemPass(), current.poemTotal()),
                compareLine("拒答恰当率", base.refusalPass(), base.refusalTotal(),
                        current.refusalPass(), current.refusalTotal()));
    }

    private String compareLine(String metricName, int basePart, int baseWhole,
                               int currentPart, int currentWhole) {
        long delta = percent(currentPart, currentWhole) - percent(basePart, baseWhole);
        String sign = delta > 0 ? "+%d".formatted(delta) : String.valueOf(delta);
        String change = delta == 0 ? "持平" : sign + "个百分点";
        return "%s：%s → %s（%s）".formatted(metricName,
                rate(basePart, baseWhole), rate(currentPart, currentWhole), change);
    }

    private long percent(int part, int whole) {
        return whole == 0 ? 0 : Math.round(part * 100.0 / whole);
    }

    private String rate(int part, int whole) {
        return whole == 0 ? "%d/%d = -" .formatted(part, whole)
                : "%d/%d = %d%%".formatted(part, whole, percent(part, whole));
    }

    /** 按题型与结局计数；两个过滤条件传 null 表示不过滤该项。 */
    private int count(java.util.function.Predicate<EvalCategory> categoryFilter, EvalOutcome outcome) {
        return (int) rows.stream()
                .filter(row -> categoryFilter == null || categoryFilter.test(row.examCase().category()))
                .filter(row -> outcome == null || row.outcome() == outcome)
                .count();
    }
}
