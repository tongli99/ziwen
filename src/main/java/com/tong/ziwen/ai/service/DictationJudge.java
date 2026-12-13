package com.tong.ziwen.ai.service;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.WordResult;
import com.tong.ziwen.ai.dto.WordVerdict;

/**
 * 听写判分：感知与判断分家的"判断"半边。
 *
 * <p>感知在视觉模型（认出每格写了什么字），判断在这里：字符串精确比对，
 * 一次 equals、不语义判断——"字写对没有"是确定性事实，交给语义判断它会为
 * 错字找借口（"大阳"长得像"太阳"就放过）。认不出的格子（null）不硬判，
 * 标存疑交家长：整条判分链路里没有任何一格是猜出来的。</p>
 */
@Component
public class DictationJudge {

    /**
     * 逐词判分：认出的字与词表一致判对，不一致判错，没认出来判存疑。
     * 家长列（parentVerdict）与结算列（settledVerdict）都从 null 起步：
     * 机器先把能给的结论当场全给，结算发生在判分之后的挂点处。
     */
    public List<WordResult> judge(List<DictationWord> words, List<String> recognizedTexts) {
        List<WordResult> results = new ArrayList<>(words.size());
        for (int i = 0; i < words.size(); i++) {
            String recognized = recognizedTexts.get(i);
            WordVerdict verdict = recognized == null
                    ? WordVerdict.UNCERTAIN
                    : recognized.equals(words.get(i).text())
                            ? WordVerdict.CORRECT
                            : WordVerdict.WRONG;
            results.add(new WordResult(words.get(i).text(), recognized, verdict, null, null));
        }
        return results;
    }
}
