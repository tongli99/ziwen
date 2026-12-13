package com.tong.ziwen.ai.service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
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
import com.tong.ziwen.ai.dto.VisionPhoto;

import lombok.extern.slf4j.Slf4j;

/**
 * 视觉模型客户端：直连 OpenAI 兼容的 {@code POST /chat/completions}，
 * 图片走 data URL（base64）。同一份"可选能力"契约、两个用途：
 * 开考读题单——{@link #recognizeWordList} 认听写单上的词表（连拼音一起），填进家长确认框；
 * 交卷改卷子——{@link #recognizeAnswerSheet} 逐格认出答卷上写了什么字。
 */
@Slf4j
@Component
public class VisionService {

    /** 连接 3 秒：纯握手，慢握手说明链路有问题，早放弃早降级。 */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

    /**
     * 读超时 60 秒，从最初的 15 秒放宽而来。视觉推理是慢功夫，多张照片认一份
     * 答卷常要二三十秒；而且这个端点会把响应头先发出来、模型答案（响应体）
     * 压后——等响应体那一下的空读同样记在读超时的账上，15 秒经常掐在半路，
     * 整场白白交家长。60 秒对齐对话模型那边 langchain4j 的默认读超时，
     * 超过这个数才认输走人工。
     */
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(60);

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

    /**
     * 答卷 OCR 提示词（v0.6.2 起）。%s 处填"1. 天空"式编号词表，约定位置。
     * 两条关键指令：写错的字照实认（不替娃改对），认不出写 null。多张照片是同一份答卷的几页。
     */
    private static final String ANSWER_SHEET_PROMPT = """
            照片是小学生听写的答卷，可能有一张或多张（一页写不下分几张拍）。
            听写的词按顺序是：
            %s
            请把全部照片当成同一份答卷，按上面的顺序，认出每个位置实际写的字。
            严格只输出 JSON 数组，数组第 1 项就是第 1 个词写在答卷上的字，
            依此类推，例如：
            ["天空","大阳",null]
            规则：
            - 写错的字也要照实认成写出来的样子，不要替孩子改成正确的字
            - 这个位置空着没写、看不清、涂改得认不出：写 null，不要顺着词表猜
            - 认出的内容只写汉字本身，不带序号、标点、拼音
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
            String content = request(WORD_LIST_PROMPT,
                    List.of(new VisionPhoto(imageBytes, contentType)));
            return WordlistParsing.parseWordList(content);
        } catch (Exception e) {
            log.warn("视觉模型认词表失败，家长手动输入", e);
            return List.of();
        }
    }

    /**
     * 认答卷照片（可多张，一页写不下连拍几张就是列表多个元素）：按词表顺序认出
     * 每格实际写的字，返回与词表<b>按位置对齐</b>的列表，长度恒等于词数，
     * 没认出来的位置是 null。
     */
    public List<String> recognizeAnswerSheet(List<VisionPhoto> photos,
                                             List<String> expectedTexts) {
        // Collections.nCopies 不收 null 元素，全 null 兜底列表自己摆
        List<String> allUnknown = new ArrayList<>(expectedTexts.size());
        for (int i = 0; i < expectedTexts.size(); i++) {
            allUnknown.add(null);
        }
        if (!available() || photos.isEmpty()) {
            return allUnknown;
        }
        try {
            String prompt = ANSWER_SHEET_PROMPT.formatted(numberedWordList(expectedTexts));
            log.debug("视觉模型提示词:{}", prompt);
            String content = request(prompt, photos);
            return AnswerSheetParsing.parseAndAlign(content, expectedTexts.size());
        } catch (Exception e) {
            log.warn("视觉模型认答卷失败，这场全部交家长", e);
            return allUnknown;
        }
    }

    /** 词表编号成"1. 天空"一列：答卷认字的位置约定全靠这份编号。 */
    private static String numberedWordList(List<String> texts) {
        StringBuilder numbered = new StringBuilder();
        for (int i = 0; i < texts.size(); i++) {
            numbered.append(i + 1).append(". ").append(texts.get(i)).append('\n');
        }
        return numbered.toString();
    }

    /**
     * 发多模态请求，抽出回答文本。多张照片就是 content 数组里多个 image_url 段
     * 发送格式：
     * {
     *   "model": "qwen4-max",                    ← payload（LinkedHashMap）
     *   "messages": [                              ← messages 数组
     *     {                                        ← userMessage
     *       "role": "user",
     *       "content": [
     *         { "type": "text",                    ← textPart
     *           "text": "照片是一份小学听写词表……" },
     *         { "type": "image_url",               ← imagePart，每张照片一段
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
     * 注意这句文案不止一个来路：拿 byte[] 躲开了转换器挑类型，躲不开读超时——
     * 读超时掐在读响应体半路时 Spring 同样包成这句（类型与 Content-Type 只是
     * 先解析出来的两个词），此时要看异常 cause 才知道是被超时掐的还是真断流。
     */
    private String request(String prompt, List<VisionPhoto> photos) throws Exception {
        AiProperties.Vision vision = properties.getVision();

        List<Map<String, Object>> contentParts = new ArrayList<>();
        contentParts.add(Map.of("type", "text", "text", prompt));
        for (VisionPhoto photo : photos) {
            String dataUrl = "data:" + imageMediaType(photo.contentType()) + ";base64,"
                    + Base64.getEncoder().encodeToString(photo.bytes());
            contentParts.add(Map.of(
                    "type", "image_url", "image_url", Map.of("url", dataUrl)));
        }
        Map<String, Object> userMessage = Map.of(
                "role", "user", "content", contentParts);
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
