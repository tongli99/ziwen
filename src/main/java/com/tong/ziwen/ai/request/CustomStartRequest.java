package com.tong.ziwen.ai.request;

import java.util.List;

import com.tong.ziwen.ai.dto.DictationWord;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 家长词表开场的请求：粘贴或拍照识别出的词语列表，可带拼音。
 *
 * <p>词表来家长上传。拼音优先来自拍照识别（视觉模型认词时顺带标的），
 * 纯粘贴的词表可以不带——开场时服务端让对话模型补齐，补不上的仍为
 * null（该词报词页降级成提示语）。</p>
 */
@Data
public class CustomStartRequest {

    /** 要听写的字/词（可带拼音），顺序即报词顺序 */
    @Valid
    @NotEmpty(message = "词表不能为空")
    @Size(max = 50, message = "一次最多听写 50 个词")
    private List<DictationWord> words;
}
