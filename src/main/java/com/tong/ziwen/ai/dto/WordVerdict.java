package com.tong.ziwen.ai.dto;

/**
 * 一个词的判分结论。
 *
 * <p>CORRECT/WRONG 是"判出来了"；UNCERTAIN 是"没认出来"。
 * 视觉模型看不清那一格写了什么（空着、涂改、鬼画符），认不出的格子只标存疑。</p>
 */
public enum WordVerdict {

    /** 写对了：认出的字与词表逐字一致。 */
    CORRECT,

    /** 写错了：认出的字与词表不一致。 */
    WRONG,

    /** 存疑：没认出来，交家长对着纸面定夺。 */
    UNCERTAIN
}
