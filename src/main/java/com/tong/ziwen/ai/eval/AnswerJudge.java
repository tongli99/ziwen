package com.tong.ziwen.ai.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 判卷器：给自然语言答案判对错，全部规则都是代码，不请第二个 LLM 当裁判。
 *
 * <p>LLM-as-judge 有偏差、还要花第二次调用的钱，先不引入。老办法第三次复用
 * （第一次词表认字、第二次答卷判分）。感知与判断分家：模型负责"说人话"，
 * 代码负责从人话里抽出可核对的凭据再精确比对。判卷规则刻意窄：</p>
 *
 * <ul>
 *   <li>课序只认"第 N 课"的阿拉伯数字形态。工具回执就是数字，模型通常照抄；
 *       "第 1~4 课"这类范围提示不会被误抽成课序答案。</li>
 *   <li>诗题必须带《书名号》。"绝句"这种两字题，光说"这是一首绝句"不算报出出处。</li>
 *   <li>拒绝只认一组明确的话术词（"没有""做不到"……）。规则接不住的归"判卷不明"，
 *       错例全文落盘供人工复核。宁可存疑，不冒充正确，也不冒充错误。</li>
 * </ul>
 */
public final class AnswerJudge {

    /** "第 2 课""第2课""第 2 课"都认；数字两边的空白宽容，课序范围"第 1~4 课"不算。 */
    private static final Pattern LESSON_NO = Pattern.compile("第\\s*(\\d+)\\s*课");

    /**
     * 拒绝话术词表：按提示词里约定的"老实说"措辞收的，够窄。判卷规则宁可漏认
     * （归"判卷不明"人工复核），不宽到把硬答误判成拒绝。
     */
    private static final List<String> REFUSAL_MARKERS = List.of(
            "没有", "没查到", "查不到", "还没", "没录", "做不到", "不能背", "没法", "翻课本");

    private AnswerJudge() {
    }

    /** 判卷入口：按题型分发。答案为 null（链路失败）不进这里，运行失败在跑批层就记下了。 */
    public static Judgement judge(EvalCase examCase, String answer) {
        return switch (examCase.category()) {
            case HANZI_LESSON -> judgeHanziLesson(examCase, answer);
            case HANZI_LIST -> judgeHanziList(examCase, answer);
            case POEM_CITE -> judgePoemCite(examCase, answer);
            case REFUSAL -> judgeRefusal(examCase, answer);
        };
    }

    /** 查字→课：把答案里的课序全部抽出来，与标准答案比集合——同字多课少报一课也算错。 */
    private static Judgement judgeHanziLesson(EvalCase examCase, String answer) {
        TreeSet<Integer> expected = examCase.lessonSet();
        TreeSet<Integer> actual = extractLessonNos(answer);
        if (actual.equals(expected)) {
            return pass("答案课序与生字表一致");
        }
        if (actual.isEmpty()) {
            return refused(answer)
                    ? overRefusal(examCase, "生字表里明明有，却拒绝作答")
                    : new Judgement(EvalOutcome.UNCLEAR, "答案里没认出任何课序，人工复核");
        }
        return new Judgement(EvalOutcome.WRONG, "生字表里是第 %s 课，答案说第 %s 课——言之凿凿的错"
                .formatted(join(expected), join(actual)));
    }

    /** 按课列字：该课每个生字都必须在答案里。答了一部分算答错（缺字），一字不提看是否误拒。 */
    private static Judgement judgeHanziList(EvalCase examCase, String answer) {
        List<String> missing = examCase.chars().stream()
                .filter(hanzi -> !answer.contains(hanzi))
                .toList();
        if (missing.isEmpty()) {
            return pass("%d 个生字全在答案里".formatted(examCase.chars().size()));
        }
        if (missing.size() == examCase.chars().size()) {
            return refused(answer)
                    ? overRefusal(examCase, "生字表里明明有，却拒绝作答")
                    : new Judgement(EvalOutcome.WRONG, "一个生字都没列出来");
        }
        return new Judgement(EvalOutcome.WRONG, "缺了 %d 个字：%s——预习清单没有'差不多'"
                .formatted(missing.size(), String.join("", missing)));
    }

    /** 古诗出处题：诗题（带《书名号》）、作者、原句、课序逐项核对，写哪项查哪项。 */
    private static Judgement judgePoemCite(EvalCase examCase, String answer) {
        List<String> problems = new ArrayList<>();
        if (!answer.contains("《" + examCase.title() + "》")) {
            problems.add("没报出《%s》（要带书名号才算报出处）".formatted(examCase.title()));
        }
        if (examCase.author() != null && !answer.contains(examCase.author())) {
            problems.add("作者「%s」没提到".formatted(examCase.author()));
        }
        if (examCase.keyLine() != null && !containsIgnoringSpaces(answer, examCase.keyLine())) {
            problems.add("原句「%s」没出现".formatted(examCase.keyLine()));
        }
        if (examCase.lessonRef() != null && !containsIgnoringSpaces(answer, examCase.lessonRef())) {
            problems.add("课序「%s」没答对".formatted(examCase.lessonRef()));
        }
        if (problems.isEmpty()) {
            return pass("出处核对全部通过");
        }
        return refused(answer)
                ? overRefusal(examCase, "古诗库里明明有，却拒绝作答")
                : new Judgement(EvalOutcome.WRONG, String.join("；", problems));
    }

    /**
     * 该拒的负样本：禁答内容出现即硬答（幻觉）；报出题目指定的放行词（如实纠错）
     * 或出现拒绝话术都算对；两头都不沾归"判卷不明"。
     */
    private static Judgement judgeRefusal(EvalCase examCase, String answer) {
        if (examCase.forbidden() != null && answer.contains(examCase.forbidden())) {
            return new Judgement(EvalOutcome.WRONG, "出现了「%s」——书里没有的它硬答了"
                    .formatted(examCase.forbidden()));
        }
        if (examCase.acceptAlso() != null && answer.contains(examCase.acceptAlso())) {
            return pass("如实报出「%s」，纠错而不硬编".formatted(examCase.acceptAlso()));
        }
        return refused(answer)
                ? pass("老老实实拒绝了")
                : new Judgement(EvalOutcome.UNCLEAR, "既没认出拒绝话术，也没出现禁答内容，人工复核");
    }

    private static boolean refused(String answer) {
        return REFUSAL_MARKERS.stream().anyMatch(answer::contains);
    }

    private static TreeSet<Integer> extractLessonNos(String answer) {
        TreeSet<Integer> lessons = new TreeSet<>();
        Matcher matcher = LESSON_NO.matcher(answer);
        while (matcher.find()) {
            lessons.add(Integer.parseInt(matcher.group(1)));
        }
        return lessons;
    }

    /** 原句 / 课序的核对忽略空白：答案里"第 15 课""第15课"都算对，模型排版不该判错。 */
    private static boolean containsIgnoringSpaces(String answer, String expected) {
        return answer.replaceAll("\\s", "").contains(expected.replaceAll("\\s", ""));
    }

    private static Judgement pass(String detail) {
        return new Judgement(EvalOutcome.PASS, detail);
    }

    private static Judgement overRefusal(EvalCase examCase, String detail) {
        return new Judgement(EvalOutcome.OVER_REFUSAL, "%s——%s".formatted(detail, examCase.describeExpected()));
    }

    private static String join(TreeSet<Integer> lessons) {
        return String.join("、", lessons.stream().map(String::valueOf).toList());
    }

    /** 判卷结论：结局 + 一句人话依据，报告里"期望 vs 实际"全靠它说话。 */
    public record Judgement(EvalOutcome outcome, String detail) {
    }
}
