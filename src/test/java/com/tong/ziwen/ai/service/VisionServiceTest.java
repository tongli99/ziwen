package com.tong.ziwen.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.tong.ziwen.ai.config.AiProperties;
import com.tong.ziwen.ai.dto.DictationWord;

/**
 * 视觉服务"可选能力"契约的测试：配置三项留空即未启用，认照片直接返回
 * 空列表、一个请求都不发——视觉服务挂了或没配，听写照样开考，家长手输词表。
 * 模型输出的解析防御不在这里测（在 WordlistParsingTest）。
 */
class VisionServiceTest {

    @Test
    void unavailableVisionYieldsEmptyList() {
        VisionService visionService = new VisionService(
                RestClient.builder(), new AiProperties());

        // AiProperties 的 vision 三项默认空串：available() 为 false，
        // 照片来了也只回空列表，不碰网络
        List<DictationWord> words = visionService.recognizeWordList(
                new byte[] {1, 2, 3}, "image/jpeg");

        assertThat(words).isEmpty();
    }
}
