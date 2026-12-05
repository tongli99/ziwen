package com.tong.ziwen.ai.service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tong.ziwen.ai.config.AiProperties;
import com.tong.ziwen.ai.dto.DictationWord;

import lombok.extern.slf4j.Slf4j;

/**
 * 视觉模型客户端：直连 OpenAI 兼容的 {@code POST /chat/completions}，
 * 图片走 data URL（base64）。当前用途是听写开场——老师发的听写单拍一张，
 * {@link #recognizeWordList} 认出词语列表（连拼音一起），填进家长确认框。
 */
@Slf4j
@Component
public class VisionService {

    /** 读超时给足：认一整页照片比一次普通对话慢，15 秒内不回就放弃走人工。 */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);

    /**
     * 词表 OCR 提示词
     */
    private static final String WORD_LIST_PROMPT = """
            照片是一份小学听写词表（老师布置的听写单或课本词语表页）。
            请按行、从左到右认出上面全部词语，并给每个词标上拼音。
            严格只输出 JSON，格式：
            {"words":[{"text":"太阳","pinyin":"tài yáng"},{"text":"天空","pinyin":"tiān kōng"}]}
            拼音用带声调的写法；照片上印了拼音就照抄，没印就按普通话标。
            词语本身不要带序号或标点；看不清的跳过，不要猜。
            """;

    private final RestClient restClient;
    private final AiProperties properties;

    /** 只读用一棵树：解析响应 JSON 与词表解析防御无关，这里只抽 content 字段。 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public VisionService(RestClient.Builder restClientBuilder, AiProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) CONNECT_TIMEOUT.toMillis());
        requestFactory.setReadTimeout((int) READ_TIMEOUT.toMillis());
        this.restClient = restClientBuilder
                .requestFactory(requestFactory)
                .build();
    }

    /** 是否已启用：地址、密钥、模型三项齐才算。少一样都不该发请求。 */
    public boolean available() {
        AiProperties.Vision vision = properties.getVision();
        return StringUtils.hasText(vision.getBaseUrl())
                && StringUtils.hasText(vision.getApiKey())
                && StringUtils.hasText(vision.getModelName());
    }

    /**
     * 认词表照片：返回按序的词与拼音。
     * 图片的媒体类型从上传文件透传：拍照是 image/jpeg，截图、相册导出的是 PNG
     */
    public List<DictationWord> recognizeWordList(byte[] imageBytes, String contentType) {
        if (!available()) {
            return List.of();
        }
        try {
            String content = request(WORD_LIST_PROMPT, imageBytes, contentType);
            return WordlistParsing.parseWordList(content);
        } catch (Exception e) {
            log.warn("视觉模型认词表失败，家长手动输入：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 发多模态请求，抽出回答文本。
     * 发送格式：
     * {
     *   "model": "qwen4-max",                    ← payload（LinkedHashMap）
     *   "messages": [                              ← messages 数组
     *     {                                        ← userMessage
     *       "role": "user",
     *       "content": [
     *         { "type": "text",                    ← textPart
     *           "text": "照片是一份小学听写词表……" },
     *         { "type": "image_url",               ← imagePart
     *           "image_url": {                     ← 嵌套的第二层 Map.of
     *             "url": "data:image/jpeg;base64,..." } }
     *       ]
     *     }
     *   ]
     * }
     * 响应体拿 {@code byte[]} 自己按 UTF-8 解，不让 RestClient 反序列化 {@code JsonNode}：
     * 因为有的 OpenAI 兼容端点（通义 compatible-mode 碰到过）把响应标成 {@code application/octet-stream}，
     * 如果RestClient 按响应的 Content-Type 挑转换器，Jackson 只认 JSON 类型，
     * 标错类型直接抛 "Error while extracting response"。模型明明答了，我们拿不到。
     */
    private String request(String prompt, byte[] imageBytes, String contentType) throws Exception {
        AiProperties.Vision vision = properties.getVision();
        String dataUrl = "data:" + imageMediaType(contentType) + ";base64,"
                + Base64.getEncoder().encodeToString(imageBytes);

        Map<String, Object> textPart = Map.of("type", "text", "text", prompt);
        Map<String, Object> imagePart = Map.of(
                "type", "image_url", "image_url", Map.of("url", dataUrl));
        Map<String, Object> userMessage = Map.of(
                "role", "user", "content", List.of(textPart, imagePart));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", vision.getModelName());
        payload.put("messages", List.of(userMessage));

        byte[] rawBytes = restClient.post()
                .uri(vision.getBaseUrl() + "/chat/completions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + vision.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(byte[].class);
        if (rawBytes == null || rawBytes.length == 0) {
            log.warn("视觉模型没回内容");
            return "";
        }
        String raw = new String(rawBytes, StandardCharsets.UTF_8);
        JsonNode root = OBJECT_MAPPER.readTree(raw);
        String content = root.path("choices").path(0).path("message").path("content").asText("");
        log.info("视觉模型原始返回：{}", content);
        return content;
    }

    /**
     * data URL 的媒体类型：拍照控件放行的是整个 image/*，PNG/HEIC 也可能来，
     * MIME 从上传文件透传，什么格式端点自己认；没带或不是 image/* 开头的（浏览器没给、请求拼的）一律回落 jpeg。
     */
    private static String imageMediaType(String contentType) {
        String normalized = contentType == null ? "" : contentType.strip().toLowerCase(Locale.ROOT);
        return normalized.startsWith("image/") ? normalized : "image/jpeg";
    }
}
