package com.tong.ziwen.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 生成式"答卷 JSON 数组"解析与对齐的测试：直调纯函数，不发请求。
 * 答卷解析与词表解析（WordlistParsingTest）是两套相反的铁律：词表去重
 * 保序，答卷<b>按位置对齐、绝不去重、绝不挪位</b>——错位比漏认危害大，
 * 漏认只是家长多点一下，错位是把对判成错。每一种不守约定都必须收敛为
 * "没认出来"，不能异常、不能挪位。
 */
class AnswerSheetParsingTest {

    @Test
    void alignsRecognizedTextsByPosition() {
        // 正常输出（围栏包裹是常态）：数组第 i 项就是第 i 个词写的字，null 占位不挪位
        List<String> aligned = AnswerSheetParsing.parseAndAlign("""
                ```json
                ["天空","大阳",null]
                ```
                """, 3);

        assertThat(aligned).containsExactly("天空", "大阳", null);
    }

    @Test
    void shorterArrayNeverShiftsPositions() {
        // 模型少认了后两个：缺的位置补 null，绝不把后面的词前移补位
        assertThat(AnswerSheetParsing.parseAndAlign("[\"天空\"]", 3))
                .containsExactly("天空", null, null);
    }

    @Test
    void extraEntriesBeyondWordCountAreDropped() {
        // 模型多吐了两项：越界丢弃，判分只对这一场的词数负责
        assertThat(AnswerSheetParsing.parseAndAlign("[\"天空\",\"太阳\",\"多余\",\"大阳\"]", 2))
                .containsExactly("天空", "太阳");
    }

    @Test
    void uncooperativeEntriesConvergeToUnknown() {
        // 序号标点剥掉；拼音混入、数字、又包了层对象：全按"没认出来"处理。
        // 对象形态是词表解析的约定，这里不认——答卷只收字符串形态
        List<String> aligned = AnswerSheetParsing.parseAndAlign(
                "[\"1. 天空\",\"tiān kōng\",5,{\"text\":\"太阳\"}]", 4);

        assertThat(aligned).containsExactly("天空", null, null, null);
    }

    @Test
    void duplicatesStayInPlace() {
        // 同一张答卷真写了两遍"天空"：照认、不去重——答卷一挪位就是判错分
        assertThat(AnswerSheetParsing.parseAndAlign("[\"天空\",\"天空\"]", 2))
                .containsExactly("天空", "天空");
    }

    @Test
    void garbageOrEmptyYieldsAllUnknown() {
        // 自由文本解说、空输出：全当没认出来，判分侧全部标存疑交家长
        assertThat(AnswerSheetParsing.parseAndAlign("照片是空白的", 2))
                .containsExactly(null, null);
        assertThat(AnswerSheetParsing.parseAndAlign("", 2)).containsExactly(null, null);
    }
}
