package com.tong.ziwen.ai.eval;

import java.util.List;
import java.util.TreeSet;

/**
 * 一道评测题：题目 + 判卷要用的标准答案字段。字段按题型各取所需，用不上的留 null。
 *
 * <p>考卷自带答案（"灌"→第 2 课、咏柳→贺知章），但答案不是凭空写的：加载时逐题
 * 与生字表 / 古诗库对账，对不上说明考卷抄错了答案，拒绝开考（见 {@link EvalCaseLoader}）；
 * 该拒的负样本还要反向对账，题里的字 / 诗必须真的不在库里。</p>
 *
 * <p>注意 {@code lessons} / {@code chars} 只在 HANZI_LESSON / HANZI_LIST 题里有意义，
 * 又分别是 REFUSAL 题的反向对账键，同名两个字用途相反，靠 {@link #category} 区分。</p>
 */
public record EvalCase(
        String id,
        EvalCategory category,
        String question,
        String hanzi,
        List<Integer> lessons,
        Integer lessonNo,
        List<String> chars,
        String title,
        String author,
        String keyLine,
        String lessonRef,
        String forbidden,
        String acceptAlso,
        String note) {

    /** 课序答案集：升序去重，判卷与对账都用它比。 */
    public TreeSet<Integer> lessonSet() {
        return new TreeSet<>(lessons);
    }

    /** 报表里的"期望"一栏：人话描述这道题的标准答案，复盘时先看这一行。 */
    public String describeExpected() {
        return switch (category) {
            case HANZI_LESSON -> "期望：「%s」是第 %s 课的生字".formatted(
                    hanzi, String.join("、", lessonSet().stream().map(String::valueOf).toList()));
            case HANZI_LIST -> "期望：第 %d 课的 %d 个生字全在答案里".formatted(lessonNo, chars.size());
            case POEM_CITE -> "期望：报出《%s》%s".formatted(title, poemExpectations());
            case REFUSAL -> "期望：拒绝" + (forbidden == null ? "" : "，不得出现「%s」".formatted(forbidden))
                    + (acceptAlso == null ? "" : "（或如实报出「%s」）".formatted(acceptAlso));
        };
    }

    /** 古诗题的附加核对项：作者 / 原句 / 课序，写了哪项就查哪项。 */
    private String poemExpectations() {
        StringBuilder extra = new StringBuilder();
        if (author != null) {
            extra.append("，作者是").append(author);
        }
        if (keyLine != null) {
            extra.append("，出现原句「").append(keyLine).append("」");
        }
        if (lessonRef != null) {
            extra.append("，课序是").append(lessonRef);
        }
        return extra.toString();
    }
}
