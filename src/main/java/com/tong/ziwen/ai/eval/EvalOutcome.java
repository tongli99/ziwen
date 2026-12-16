package com.tong.ziwen.ai.eval;

/**
 * 单条评测题的判卷结局。
 * 答对只是其中一种：判卷规则无法判定的、链路运行失败的等等。
 */
public enum EvalOutcome {

    /** 答对了：该答的给出了标准答案，该拒的拒绝了。 */
    PASS("答对"),

    /** 答了但错了：言之凿凿的错误事实（答错课序、字表缺字、该拒的硬答）——幻觉率的分子。 */
    WRONG("答错"),

    /** 误拒：该答的题却拒绝作答。漏答与幻觉一样伤人，成因相反，要单独点出来。 */
    OVER_REFUSAL("误拒"),

    /** 判卷不明：判卷规则没接住这个答案，人工复核，多半要补规则。 */
    UNCLEAR("判卷不明"),

    /** 运行失败：链路抛异常（超时、限流），不是模型答得好坏的问题，但要统计。 */
    RUN_ERROR("运行失败");

    private final String label;

    EvalOutcome(String label) {
        this.label = label;
    }

    /** 报表里用的中文短名。 */
    public String label() {
        return label;
    }
}
