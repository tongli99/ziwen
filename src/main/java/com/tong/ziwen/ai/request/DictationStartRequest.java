package com.tong.ziwen.ai.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 开始一场听写的请求。
 */
@Data
public class DictationStartRequest {

    /**
     * 听哪一课的生字。校验上限只给个宽松的 999：真实范围由生字表里
     * 录了什么说了算（查无此课在服务端按业务异常报）。
     */
    @NotNull(message = "不能为空")
    @Min(value = 1, message = "课序从 1 开始")
    @Max(value = 999, message = "课序太大了吧")
    private Integer lessonNo;
}
