package com.tong.ziwen.ai.tts;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.tong.ziwen.ai.config.AiProperties;

/**
 * 两套语音接口格式"可选能力"契约的测试：配置留空即未启用，合成直接返回
 * empty、一个请求都不发——语音没配或挂了，听写退回拼音，照样开考。
 * 接口格式的报文细节不在这里测：那是真机联调第一步 curl 的事。
 */
class TtsClientAvailabilityTest {

    @Test
    void unavailableQwenFormatYieldsEmptyWithoutAnyRequest() {
        QwenTtsClient client = new QwenTtsClient(
                RestClient.builder().build(), new AiProperties());

        // AiProperties 的 tts 各项默认空串：available 为 false，
        // 合成请求来了也只回 empty，不碰网络
        assertThat(client.available()).isFalse();
        assertThat(client.synthesize("太阳")).isEmpty();
    }

    @Test
    void unavailableOpenAiFormatYieldsEmptyWithoutAnyRequest() {
        OpenAiCompatibleTtsClient client = new OpenAiCompatibleTtsClient(
                RestClient.builder().build(), new AiProperties());

        assertThat(client.available()).isFalse();
        assertThat(client.synthesize("太阳")).isEmpty();
    }
}
