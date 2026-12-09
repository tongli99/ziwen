package com.tong.ziwen.ai.config;

import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.tong.ziwen.ai.tts.OpenAiCompatibleTtsClient;
import com.tong.ziwen.ai.tts.QwenTtsClient;
import com.tong.ziwen.ai.tts.TtsClient;

import lombok.RequiredArgsConstructor;

/**
 * 语音合成客户端装配（v0.6.1 起）：每种配置选自己实现。
 *
 * <p>TTS 市场没有一套人人认的协议，所以与 chat 那些直接用标准客户端不同，
 * 这里自己立端口（TtsClient），不同接口格式各写实现，按配置的 provider选定。</p>
 */
@Configuration
@RequiredArgsConstructor
public class TtsConfig {

    /** 读超时给足：合成一句要几秒，百炼接口格式还要再下载一次音频，15 秒内不回就降级。 */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);

    private final AiProperties properties;

    @Bean
    public TtsClient ttsClient(RestClient.Builder restClientBuilder) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) CONNECT_TIMEOUT.toMillis());
        requestFactory.setReadTimeout((int) READ_TIMEOUT.toMillis());
        RestClient restClient = restClientBuilder
                .requestFactory(requestFactory)
                .build();
        return switch (properties.getTts().getProvider()) {
            case QWEN -> new QwenTtsClient(restClient, properties);
            case OPENAI_COMPATIBLE -> new OpenAiCompatibleTtsClient(restClient, properties);
        };
    }
}
