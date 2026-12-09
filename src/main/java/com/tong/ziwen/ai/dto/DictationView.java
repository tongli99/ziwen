package com.tong.ziwen.ai.dto;

import java.util.List;

/**
 * 听写状态的下发投影：前端渲染只靠它，信息随阶段收紧。
 *
 * <p>报词中只给当前词的拼音，words 下发空列表，未来的词不下发。
 * 最后一个词报完，finished 置位，currentPinyin 收起、words 全量放出</p>
 *
 * <p>audioAvailable（v0.6.1 起）只说"语音配置齐没齐"，随每个投影下发：
 * 前端据此选报词引擎——读音可用了音频本身就是节拍器，没配就退回拼音 +
 * 倒计时，两套引擎同一条状态机。</p>
 */
public record DictationView(int lessonNo, String edition, int total,
                            int currentIndex, String currentPinyin,
                            boolean finished, List<DictationWord> words,
                            boolean audioAvailable) {
}
