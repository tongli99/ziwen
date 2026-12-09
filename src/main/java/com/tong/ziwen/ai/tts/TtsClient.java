package com.tong.ziwen.ai.tts;

import java.util.Optional;

/**
 * 报词语音合成的端口：主流程只认"文本进、wav 出"。
 *
 * <p>语音是系列里第四份模型配置（chat、embedding、vision 之后），也是第一个
 * 市场没有统一协议的能力：前三棒的请求都有"OpenAI 兼容"这层，拿标准客户端直连就行；
 * 但TTS 没有标准，如百炼 qwen-audio-tts 走自家接口格式，
 * 其他提供方有实现 OpenAI 兼容的 /audio/speech。标准分裂。
 * 所以这里立一个自己的接口，两套接口格式各自实现，用配置切换（见 TtsConfig）。</p>
 *
 * <p>读音是听写的增强不是依赖：未配置或合成失败一律返回 empty，
 * 由上层降级到拼音兜底，不向上抛异常。</p>
 */
public interface TtsClient {

    /** 地址、密钥、模型、音色四项齐才算启用；少一样都不该发请求（两家接口格式里 voice 都是必填参数）。 */
    boolean available();

    /**
     * 合成一段 wav 读音。
     *
     * <p>调用方（听写报词）只关心成不成，不关心哪家接口格式；失败返回 empty，
     * 由调用方决定降级路径。</p>
     */
    Optional<byte[]> synthesize(String text);
}
