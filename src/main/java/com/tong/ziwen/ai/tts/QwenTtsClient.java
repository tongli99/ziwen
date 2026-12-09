package com.tong.ziwen.ai.tts;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tong.ziwen.ai.config.AiProperties;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 百炼原生接口格式的语音合成客户端（qwen-audio-tts 系列的 SpeechSynthesizer 端点）。
 *
 * <p>百炼的 OpenAI 兼容模式只盖 chat 与 embedding，没有 /audio/speech——
 * 想零新账号用百炼读音，就得吃它自家的接口格式：请求体是 DashScope 私有结构，
 * 非流式响应回的不是音频字节，而是一段 24 小时有效的音频 URL，合成、下载
 * 两跳才拿到音频。这些差异全部关在本类里，不外溢到调用方。</p>
 *
 * <p>端点与参数跟着模型文档走，不按家族惯例外推：qwen-audio-tts 不走
 * qwen3-tts 的 aigc/multimodal-generation 路径（错走服务端报 400 url
 * error），而是语音服务线自己的 SpeechSynthesizer；voice 必填且音色与
 * 模型绑定，拿别家家族的音色名报 InvalidParameter；format 不传默认
 * mp3，单流拼接只吃 wav，必须显式要。</p>
 */
@Slf4j
@RequiredArgsConstructor
public class QwenTtsClient implements TtsClient {

    /** 只读用一棵树：响应只抽音频 URL 一个字段，防御解析没有对象可谈。 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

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
        try {
            String audioUrl = requestAudioUrl(text);
            if (audioUrl == null) {
                return Optional.empty();
            }
            byte[] audio = download(audioUrl);
            if (audio == null || audio.length == 0) {
                log.warn("音频下载回来是空的，本词降级为拼音：{}", audioUrl);
                return Optional.empty();
            }
            return Optional.of(audio);
        } catch (Exception e) {
            log.warn("百炼语音合成失败，本词降级为拼音：{}", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 第一跳：发合成请求，收回音频 URL。
     *
     * <p>voice 必填：这个端点的音色与模型绑定，留空或拿别家的音色名都是
     * InvalidParameter。format 写死 wav：不传默认 mp3，进不了单流拼接。
     * 合成普通话不需要语言参数——qwen3-tts 家族的 language_type 在这个
     * 端点没有对应物。响应按原始字节收再自己解 UTF-8，不让 RestClient
     * 按响应头挑转换器——兼容端点把 Content-Type 标得不规范时，Jackson
     * 会直接拒收。</p>
     */
    private String requestAudioUrl(String text) throws Exception {
        AiProperties.Tts tts = properties.getTts();
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("text", text);
        input.put("voice", tts.getVoice());
        input.put("format", "wav");
        Map<String, Object> payload = Map.of("model", tts.getModelName(), "input", input);

        byte[] rawBytes = restClient.post()
                .uri(tts.getBaseUrl() + "/services/audio/tts/SpeechSynthesizer")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tts.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(byte[].class);
        if (rawBytes == null || rawBytes.length == 0) {
            log.warn("百炼语音合成没回内容");
            return null;
        }
        String body = new String(rawBytes, StandardCharsets.UTF_8);
        JsonNode root = OBJECT_MAPPER.readTree(body);
        String audioUrl = root.path("output").path("audio").path("url").asText("");
        if (audioUrl.isEmpty()) {
            // 200 不等于成功：URL 缺席可能是错误响应混进响应体，也可能是接口格式
            // 又变了。把响应体前段打进日志，哪一种一眼见真相——降级可以对娃
            // 静默，不能对排障的大人也静默
            log.warn("合成响应里没有音频 URL：{}",
                    body.length() > 500 ? body.substring(0, 500) + "…" : body);
            return null;
        }
        return audioUrl;
    }

    /**
     * 第二跳：下载音频本体。URL 是百炼签名的公开地址，不带鉴权头。
     *
     * <p>必须传 URI 对象而不是字符串：签好的 URL 查询串里带着 percent 转义
     * （Signature=…%2F…%3D），字符串进 RestClient 会被当模板再编一次码，
     * %2F 变 %252F，签名对不上，OSS 回 403 SignatureDoesNotMatch。
     * 签名 URL 是别人算好的哈希，只能原样发，任何组件都不许再碰。</p>
     */
    private byte[] download(String audioUrl) {
        return restClient.get()
                .uri(URI.create(audioUrl))
                .retrieve()
                .body(byte[].class);
    }
}
