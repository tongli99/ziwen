package com.tong.ziwen.ai.dto;

/**
 * 一个词的判分记录：机器判与家长判双轨并存，互不改写。
 *
 * <p>verdict 是机器结论（视觉认字加代码比对得出），生成后不再改动；
 * parentVerdict 是家长对着纸面点的对/错（null=没点过）。两轨不合并成
 * "最终结果"存库：机器判了什么、家长改了什么要分得清。
 * 家长改判可成为视觉模型可追溯的对账样本。</p>
 *
 * <p>settledVerdict 是第三列——结算轨（v0.6.3 起）：这个词已经按哪个
 * 结论记过错词本的账。结算永远跟着最终结论走，结论没变不重复记账。</p>
 */
public record WordResult(
        /** 应写的词。 */
        String word,
        /** 视觉模型认出的字，null=没认出来。 */
        String recognized,
        /** 机器判的对/错/存疑。 */
        WordVerdict verdict,
        /** 家长点的对/错，null=没点过；再点一下同一个即清回 null。 */
        WordVerdict parentVerdict,
        /** 已结算进错词本的结论，null=还没结算过；存疑没有结论，结算状态原地不动。 */
        WordVerdict settledVerdict) {

    /** 最终结论：家长点过的听家长的，没点的用机器判——成绩取家长优先。 */
    public WordVerdict effectiveVerdict() {
        return parentVerdict != null ? parentVerdict : verdict;
    }
}
