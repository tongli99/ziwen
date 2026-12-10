package com.tong.ziwen.ai.request;

import com.tong.ziwen.ai.dto.WordVerdict;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 家长改判一个词的请求。
 */
@Data
public class DictationOverrideRequest {

    /**
     * 改判第几个词（0 起）。校验上限只给宽松的 99：真实范围由这场
     * 判了几个词说了算（越界在服务端按业务异常报）。
     */
    @NotNull(message = "词序不能为空")
    @Min(value = 0, message = "词序从 0 开始")
    @Max(value = 99, message = "词序太大了吧")
    private Integer wordIndex;

    /**
     * 家长的结论：CORRECT 或 WRONG；null=取消改判（退回机器判）。
     * 不接受：UNCERTAIN。
     */
    private WordVerdict verdict;
}
