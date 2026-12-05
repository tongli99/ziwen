package com.tong.ziwen.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.tong.ziwen.ai.dto.DictationWord;

/**
 * 生成式"词表 JSON"解析的测试：直调纯函数，不发请求。"约定"对生成式模型
 * 只是期望——围栏包裹、序号混入、拼音夹带、退回字符串数组都会在真实输出里
 * 出现，每一种都必须收敛为"跳过这一项"而不是异常。词表识别外加去重与封顶；
 * 拼音补全的回填一并对不上不收。两处调用方（视觉识别、拼音补全）共用
 * 这套防御，测试也就只有这一份。
 */
class WordlistParsingTest {

    @Test
    void wordListOcrCleansAndDedupes() throws Exception {
        List<DictationWord> words = WordlistParsing.parseWordList("""
                {"words":[{"text":"太阳","pinyin":"tài yáng"},{"text":"太阳","pinyin":"tài yáng"},
                {"text":"1. 天空","pinyin":"tiān kōng"},{"text":"","pinyin":""},
                {"text":"tài yáng","pinyin":"tiān"},{"text":"冬天"}]}
                """);

        // 序号剥掉、空项与拼音混进 text 的整项丢弃；重复词只留一个；
        // 没标拼音的词照收（照片没印拼音是常态），拼音为 null
        assertThat(words).containsExactly(
                new DictationWord("太阳", "tài yáng"),
                new DictationWord("天空", "tiān kōng"),
                new DictationWord("冬天", null));
    }

    @Test
    void wordListOcrStripsBogusPinyin() throws Exception {
        // 模型把字当拼音标（拼音里混进汉字）：词留下、拼音当没有——
        // 报词页的拼音是家长念词的依据，宁缺勿错
        List<DictationWord> words = WordlistParsing.parseWordList(
                "{\"words\":[{\"text\":\"长江\",\"pinyin\":\"长 cháng jiāng\"}]}");

        assertThat(words).containsExactly(new DictationWord("长江", null));
    }

    @Test
    void wordListOcrAcceptsLegacyStringArray() throws Exception {
        // 模型没按新格式来、退回纯字符串数组：词照收，拼音当没有
        List<DictationWord> words = WordlistParsing.parseWordList(
                "{\"words\":[\"太阳\",\"天空\"]}");

        assertThat(words).containsExactly(
                new DictationWord("太阳", null),
                new DictationWord("天空", null));
    }

    @Test
    void wordListOcrDedupesBeforeHittingCap() throws Exception {
        // 模型抽风复读同一个词两百遍：去重先于封顶生效，只留一个。
        // 封顶 50 是防"真有几百个不同的词"把听写撑爆的第二道闸
        StringBuilder json = new StringBuilder("{\"words\":[");
        for (int i = 0; i < 200; i++) {
            json.append("{\"text\":\"词\",\"pinyin\":\"cí\"}").append(i < 199 ? "," : "");
        }
        json.append("]}");

        assertThat(WordlistParsing.parseWordList(json.toString()))
                .containsExactly(new DictationWord("词", "cí"));
    }

    @Test
    void wordListOcrGarbageYieldsEmpty() throws Exception {
        // 认不出词表：返回空，家长手动输入，不拦着开考
        assertThat(WordlistParsing.parseWordList("照片是空白的")).isEmpty();
        assertThat(WordlistParsing.parseWordList("")).isEmpty();
    }

    @Test
    void fillsOnlyMissingPinyinByWordText() {
        List<DictationWord> words = List.of(
                new DictationWord("太阳", "tài yáng"),   // 已有拼音：模型说什么都不动它
                new DictationWord("冬天", null),
                new DictationWord("长大", null));

        // 围栏包裹是真实输出的常态；"长大"验证按词定音的期望场景
        List<DictationWord> filled = WordlistParsing.mergeMissing(words, """
                ```json
                {"words":[{"text":"冬天","pinyin":"dōng tiān"},
                {"text":"长大","pinyin":"zhǎng dà"}]}
                ```
                """);

        assertThat(filled).containsExactly(
                new DictationWord("太阳", "tài yáng"),
                new DictationWord("冬天", "dōng tiān"),
                new DictationWord("长大", "zhǎng dà"));
    }

    @Test
    void rejectsBogusPinyinAndUninvitedWords() {
        List<DictationWord> words = List.of(
                new DictationWord("长江", null),
                new DictationWord("天空", null));

        // 拼音混进汉字：这个词当没标，宁缺勿错；模型自作主张加的"大地"
        // 不在词表里：不收——词对不上的一律不回填
        List<DictationWord> filled = WordlistParsing.mergeMissing(words,
                "{\"words\":[{\"text\":\"长江\",\"pinyin\":\"长 cháng jiāng\"},"
                        + "{\"text\":\"大地\",\"pinyin\":\"dà dì\"}]}");

        assertThat(filled).containsExactly(
                new DictationWord("长江", null),
                new DictationWord("天空", null));
    }

    @Test
    void garbageResponseKeepsWordsUnchanged() {
        List<DictationWord> words = List.of(new DictationWord("冬天", null));

        // 自由文本解说、空响应：全当没标，原样返回
        assertThat(WordlistParsing.mergeMissing(words, "今天天气不错"))
                .containsExactly(new DictationWord("冬天", null));
        assertThat(WordlistParsing.mergeMissing(words, ""))
                .containsExactly(new DictationWord("冬天", null));
    }
}
