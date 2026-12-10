package com.tong.ziwen.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.WordResult;
import com.tong.ziwen.ai.dto.WordVerdict;

/**
 * 判分"判断"半边的测试：感知与判断分家——认出什么记什么（VisionService 的
 * 契约），对错由这里的精确比对定，认不出的不硬判。判分链路的可信度就押在
 * 这条直白的规则上，测试也直白。
 */
class DictationJudgeTest {

    @Test
    void exactMatchJudgesCorrectAndDifferencesJudgeWrong() {
        List<WordResult> results = new DictationJudge().judge(
                List.of(new DictationWord("天空", "tiān kōng"),
                        new DictationWord("太阳", "tài yáng"),
                        new DictationWord("冬天", "dōng tiān")),
                Arrays.asList("天空", "大阳", null));

        // "大阳"长得像"太阳"也不放过：判断是 equals，不是语义相似；
        // 没认出来的不硬判，标存疑交家长
        assertThat(results).extracting(WordResult::verdict)
                .containsExactly(WordVerdict.CORRECT, WordVerdict.WRONG, WordVerdict.UNCERTAIN);
        // 感知如实留证：认出什么记什么，对错留给家长核
        assertThat(results).extracting(WordResult::recognized)
                .containsExactly("天空", "大阳", null);
    }

    @Test
    void parentColumnStartsEmpty() {
        List<WordResult> results = new DictationJudge().judge(
                List.of(new DictationWord("天空", null)), List.of("天空"));

        // 机器先把能给的结论当场全给，家长的第一次点击只发生在"不服"那一刻
        assertThat(results).extracting(WordResult::parentVerdict).containsOnlyNulls();
        assertThat(results.get(0).effectiveVerdict()).isEqualTo(WordVerdict.CORRECT);
    }
}
