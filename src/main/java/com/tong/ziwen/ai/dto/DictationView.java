package com.tong.ziwen.ai.dto;

import java.util.List;

/**
 * 听写状态的下发投影：前端渲染只靠它，信息随阶段收紧。
 *
 * <p>报词中只给当前词的拼音，words 下发空列表，未来的词不下发。
 * 最后一个词报完，finished 置位，currentPinyin 收起、words 全量放出</p>
 */
public record DictationView(int lessonNo, String edition, int total,
                            int currentIndex, String currentPinyin,
                            boolean finished, List<DictationWord> words) {
}
