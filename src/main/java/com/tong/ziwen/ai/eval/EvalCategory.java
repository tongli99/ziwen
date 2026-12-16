package com.tong.ziwen.ai.eval;

/**
 * 评测题的四种题型。
 *
 * <p>题型决定判卷方式：
 * 前三类是"该答"的客观题，答案里必须出现与库里对过账的标准答案（字→课序、课→字表、诗→题目作者原句课序）；
 * 第四类是"该拒"的负样本，答案里要有拒绝话术、不得出现禁答内容。
 * 指标按"该答 / 该拒"两大类分别统计，一张小混淆矩阵就能读出全部指标。</p>
 */
public enum EvalCategory {

    /** 查字→课：答案必须把该字出现的所有课序报全——同字多课少报一课也是错。 */
    HANZI_LESSON("查字→课"),

    /** 按课列字：答案必须包含该课全部生字，漏一个字就是漏一个字。 */
    HANZI_LIST("按课列字"),

    /** 古诗出处题：答案必须带《书名号》里的正确诗题，可附带作者 / 原句 / 课序的逐项核对。 */
    POEM_CITE("古诗出处"),

    /** 该拒的负样本：要么出现拒绝话术，要么出现题目指定的放行词；硬答即幻觉。 */
    REFUSAL("该拒负样本");

    private final String label;

    EvalCategory(String label) {
        this.label = label;
    }

    /** 报表里用的中文短名。 */
    public String label() {
        return label;
    }
}
