package com.tong.ziwen.ai.service;

import java.util.List;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.tong.ziwen.ai.dto.DictationWord;

import dev.langchain4j.model.chat.ChatModel;
import lombok.extern.slf4j.Slf4j;

/**
 * 拼音补全器：词表里缺拼音的词，交给对话模型一次补齐。
 */
@Slf4j
@Component
public class PinyinFiller {

    private final ChatModel chatModel;

    public PinyinFiller(ChatModel chatModel) {
        this.chatModel = chatModel;
    }

    /**
     * 补齐词表里缺的拼音，返回同序的新列表。只把缺拼音的词收集起来发一次请求
     */
    public List<DictationWord> fillMissing(List<DictationWord> words) {
        List<DictationWord> missing = words.stream()
                .filter(word -> word.pinyin() == null)
                .toList();
        if (missing.isEmpty()) {
            return words;
        }
        try {
            String content = chatModel.chat(buildPrompt(missing));
            log.info("拼音补全原始返回：{}", content);
            return WordlistParsing.mergeMissing(words, content);
        } catch (Exception e) {
            log.warn("拼音补全失败，缺拼音的词降级回提示语：{}", e.getMessage());
            return words;
        }
    }

    /**
     * 补拼音提示词
     */
    private static String buildPrompt(List<DictationWord> missingWords) {
        String wordArray = missingWords.stream()
                .map(word -> "\"" + word.text() + "\"")
                .collect(Collectors.joining(",", "[", "]"));
        return """
                给下面这份小学听写词表里的每个词标注标准拼音。
                严格只输出 JSON，格式：
                {"words":[{"text":"太阳","pinyin":"tài yáng"}]}
                拼音用带声调的写法；多音字按词语里的读音标，轻声照标。
                只标给出的词，不要增删改词本身。
                词表：""" + wordArray;
    }
}
