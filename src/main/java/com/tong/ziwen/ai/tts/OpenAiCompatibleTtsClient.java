package com.tong.ziwen.ai.tts;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import com.tong.ziwen.ai.config.AiProperties;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * OpenAI 兼容 /audio/speech 的语音合成客户端。
 *
 * <p>与百炼接口格式的差别只有一处：收音频字节，没有"URL 再下载"。
 * 连接参数两套接口格式完全同构（地址、密钥、模型、音色），所以同一个 Tts
 * 配置组翻一档 provider 就能换到这类提供方。</p>
 */
@Slf4j
@RequiredArgsConstructor
public class OpenAiCompatibleTtsClient implements TtsClient {

    private final RestClient restClient;
    private final AiProperties properties;

    @Override
    public boolean available() {
        AiProperties.Tts tts = properties.getTts();
        return StringUtils.hasText(tts.getBaseUrl())
                && StringUtils.hasText(tts.getApiKey())
                && StringUtils.hasText(tts.getModelName())
                && StringUtils.hasText(tts.getVoice());
    }

    @Override
    public Optional<byte[]> synthesize(String text) {
        if (!available()) {
            return Optional.empty();
        }
        AiProperties.Tts tts = properties.getTts();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", tts.getModelName());
        payload.put("input", text);
        payload.put("response_format", "wav");
        payload.put("voice", tts.getVoice());

        try {
            byte[] audio = restClient.post()
                    .uri(tts.getBaseUrl() + "/audio/speech")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tts.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(byte[].class);
            if (audio == null || audio.length == 0) {
                log.warn("语音合成没回音频");
                return Optional.empty();
            }
            return Optional.of(audio);
        } catch (Exception e) {
            log.warn("语音合成失败，本词降级为拼音：{}", e.getMessage());
            return Optional.empty();
        }
    }
}
