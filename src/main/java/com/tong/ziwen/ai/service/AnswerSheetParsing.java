package com.tong.ziwen.ai.service;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 生成式模型"答卷 JSON 数组"输出的防御性解析与对齐，
 * 供 {@link VisionService#recognizeAnswerSheet} 一处使用。
 * 约定：数组第 i 项是第 i 个词在答卷上写的字，没认出来的位置是 null。
 *
 * <p>与词表解析（{@link WordlistParsing}）刻意分成两个类，因为两条铁律相反：
 * 词表解析去重保序、自由文本都能兜；答卷解析<b>严格按位置对齐、绝不去重</b>
 * 同一张答卷写两遍"天空"是娃的真实作答，一旦挪位就是判错分。</p>
 */
final class AnswerSheetParsing {

    /** 只读用一棵树：坏 JSON 抛异常，在这里收敛成"全没认出来"，不向上炸。 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private AnswerSheetParsing() {
    }

    /**
     * 把模型输出对齐成"每格认出了什么"：返回长度恒等于词数，没认出来的位置是 null。
     * 三条防御线，每一条都收敛为"没认出来"而不是异常或挪位：
     * <ol>
     * <li>输出里找不到 JSON 数组（自由文本、围栏外全是解说）：全 null</li>
     * <li>数组比词数短（跳号、少认）：缺的位置 null，绝不前移补位；比词数长：越界丢弃</li>
     * <li>某一项不是纯汉字字符串（序号标点夹带、拼音混入、又包了层对象、数字）：
     * 这一项 null——只收字符串形态，对象形态是词表解析的约定，这里不认</li>
     * </ol>
     */
    static List<String> parseAndAlign(String content, int wordCount) {
        List<String> aligned = new ArrayList<>(wordCount);
        for (int i = 0; i < wordCount; i++) {
            aligned.add(null);
        }
        try {
            // 模型爱把 JSON 包进 ```json 围栏、前后带解说：截取第一个 [ 到最后一个 ]
            int start = content.indexOf('[');
            int end = content.lastIndexOf(']');
            if (start < 0 || end <= start) {
                return aligned;
            }
            JsonNode array = OBJECT_MAPPER.readTree(content.substring(start, end + 1));
            if (!array.isArray()) {
                return aligned;
            }
            for (int i = 0; i < array.size() && i < wordCount; i++) {
                JsonNode item = array.get(i);
                if (item.isTextual()) {
                    // 汉字清洗闸与词表共用：剥序号标点、拼音混入不收、超长不收
                    aligned.set(i, WordlistParsing.cleanHanzi(item.asText(null)));
                }
            }
        } catch (Exception e) {
            return aligned;
        }
        return aligned;
    }
}
