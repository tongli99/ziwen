package com.tong.ziwen.ai.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tong.ziwen.ai.dto.DictationWord;

/**
 * 生成式模型"词表 JSON"输出的防御性解析：
 * 词表照片识别（{@link VisionService}）与 拼音补全（{@link PinyinFiller}）两处模型调用共用。
 * {@code {"words":[{"text":"太阳","pinyin":"tài yáng"}]}}
 */
final class WordlistParsing {

    /** 一个听写条目的长度上限（字或词，拼音、拉丁字母不算汉字）。与 CustomStartRequest 的单词上限同源：一个防模型抽风，一个防粘贴事故。 */
    static final int MAX_TEXT_CODE_POINTS = 8;

    /** 词表条目数上限：去重之后仍照收的"真有几百个不同的词"的第二道闸。 */
    private static final int MAX_WORDS = 50;

    /** 只读用一棵树：坏 JSON 抛异常，由调用方的 catch 兜住降级，不在这里拦。 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /**
     * 汉字清洗闸：剥掉首尾的序号/标点（"1. 天空"→"天空"、"太阳。"→"太阳"），
     * 压掉内部空白（"冬 天"→"冬天"），再要求<b>剩下的每个字符都是汉字</b>且长度 1~8
     * 拼音、拉丁字母夹在中间的一律不收（返回 null，按没认出来处理）。
     * 清洗放在校验前：词表照片带序号是常态，整项丢弃反而丢信息。
     */
    private static final Pattern EDGE_JUNK = Pattern.compile("^[^\\p{IsHan}]+|[^\\p{IsHan}]+$");

    private WordlistParsing() {
    }

    /**
     * 截取首尾花括号之间的内容再解析。
     * 模型爱把 JSON 包进 ```json 围栏，前后还带解说。
     */
    static JsonNode extractJson(String content) throws Exception {
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return OBJECT_MAPPER.missingNode();
        }
        return OBJECT_MAPPER.readTree(content.substring(start, end + 1));
    }

    /**
     * 解析词表 OCR 输出。同样防御：剥围栏、词过"纯汉字"闸、拼音过清洗闸、去重保序、封顶。
     * 约定的 {@code {text, pinyin}} 对象
     */
    static List<DictationWord> parseWordList(String content) throws Exception {
        JsonNode words = extractJson(content).path("words");
        if (!words.isArray()) {
            return List.of();
        }
        List<DictationWord> cleaned = new ArrayList<>();
        Set<String> seenTexts = new HashSet<>();
        for (JsonNode word : words) {
            String text;
            String pinyin;
            if (word.isObject()) {
                text = cleanHanzi(word.path("text").asText(null));
                pinyin = cleanPinyin(word.path("pinyin").asText(null));
            } else {
                text = cleanHanzi(word.asText(null));
                pinyin = null;
            }
            if (text == null || !seenTexts.add(text)) {
                continue;
            }
            cleaned.add(new DictationWord(text, pinyin));
            if (cleaned.size() >= MAX_WORDS) {
                break;
            }
        }
        return cleaned;
    }

    /**
     * 拼音补全输出按词文本回填：词对不上的（模型自作主张加的、改写的）不收，
     * 拼音含糊的（过不了清洗闸）不收，缺拼音的词保持 null。
     * 整段输出连 JSON 都不是时，全部当没标，原样返回
     */
    static List<DictationWord> mergeMissing(List<DictationWord> words, String content) {
        Map<String, String> filledByWord = new HashMap<>();
        try {
            JsonNode entries = extractJson(content).path("words");
            if (entries.isArray()) {
                for (JsonNode entry : entries) {
                    String text = cleanHanzi(entry.path("text").asText(null));
                    String pinyin = cleanPinyin(entry.path("pinyin").asText(null));
                    if (text != null && pinyin != null) {
                        filledByWord.put(text, pinyin);
                    }
                }
            }
        } catch (Exception e) {
            return words;
        }
        return words.stream()
                .map(word -> word.pinyin() == null
                        ? new DictationWord(word.text(), filledByWord.get(word.text()))
                        : word)
                .toList();
    }

    static String cleanHanzi(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = EDGE_JUNK.matcher(raw.strip()).replaceAll("")
                .replaceAll("\\s+", "");
        int length = cleaned.codePointCount(0, cleaned.length());
        if (length == 0 || length > MAX_TEXT_CODE_POINTS) {
            return null;
        }
        boolean allHanzi = cleaned.codePoints()
                .allMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN);
        return allHanzi ? cleaned : null;
    }

    /**
     * 拼音清洗闸：边角空白剥掉、内部空白压成单空格，空串归 null
     * （词表没印拼音、模型没标，都是常态）。混进汉字的一律不收——
     * 拼音里出现汉字，说明模型把字当成了拼音标注；
     */
    static String cleanPinyin(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.strip().replaceAll("\\s+", " ");
        if (cleaned.isEmpty()) {
            return null;
        }
        boolean hasHanzi = cleaned.codePoints()
                .anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN);
        return hasHanzi ? null : cleaned;
    }
}
