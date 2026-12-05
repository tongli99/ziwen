package com.tong.ziwen.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.tong.ziwen.ai.dto.DictationWord;

import dev.langchain4j.model.chat.ChatModel;

/**
 * 拼音补全的编排测试：直通与降级两条路径。解析与回填的防御在
 * WordlistParsingTest（同一套防御，测试也只有一份）——这里只验证
 * "缺拼音才发请求、失败不拦开考"这两个行为契约。
 */
class PinyinFillerTest {

    @Test
    void allWordsHavePinyinMeansNoModelCall() {
        ChatModel chatModel = mock(ChatModel.class);

        // 拍照识别通常全带拼音：直通，一次请求都不发
        new PinyinFiller(chatModel).fillMissing(List.of(new DictationWord("太阳", "tài yáng")));

        verify(chatModel, never()).chat(anyString());
    }

    @Test
    void modelFailureDegradesToInput() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.chat(anyString())).thenThrow(new RuntimeException("模型挂了"));
        List<DictationWord> words = List.of(new DictationWord("冬天", null));

        // 补全失败不拦开考：词原样进状态机，缺拼音的词报词页降级成提示语
        assertThat(new PinyinFiller(chatModel).fillMissing(words))
                .containsExactly(new DictationWord("冬天", null));
    }
}
