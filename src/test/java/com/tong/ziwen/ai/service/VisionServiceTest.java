package com.tong.ziwen.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.tong.ziwen.ai.config.AiProperties;
import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.VisionPhoto;

/**
 * 视觉服务"可选能力"契约的测试：配置三项留空即未启用，认照片一个请求都不发
 * ——视觉服务挂了或没配，听写照样开考（词表回空、家长手输），判分照样判完
 * （答卷回全 null、全部标存疑交家长）。多张照片只是列表多个元素，契约不变。
 * 模型输出的解析防御不在这里测（词表在 WordlistParsingTest、答卷在 AnswerSheetParsingTest）。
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

    @Test
    void unavailableVisionYieldsAllUnknownAnswerSheet() {
        VisionService visionService = new VisionService(
                RestClient.builder(), new AiProperties());

        // 没配置：照片来了（一张或多张）一个请求都不发，全 null——
        // 判分侧全部标存疑，不拦着出成绩
        List<String> recognized = visionService.recognizeAnswerSheet(
                List.of(new VisionPhoto(new byte[] {1, 2, 3}, "image/jpeg"),
                        new VisionPhoto(new byte[] {4, 5}, "image/png")),
                List.of("天空", "太阳"));

        assertThat(recognized).containsExactly(null, null);
    }

    @Test
    void emptyPhotoListYieldsAllUnknownAnswerSheet() {
        VisionService visionService = new VisionService(
                RestClient.builder(), new AiProperties());

        // 一张照片都没传（不拍照直接交卷的同一条路）：全 null，家长手动点
        List<String> recognized = visionService.recognizeAnswerSheet(
                List.of(), List.of("天空"));

        assertThat(recognized).containsExactly((String) null);
    }
}
