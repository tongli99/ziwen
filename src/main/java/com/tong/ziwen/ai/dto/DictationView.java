package com.tong.ziwen.ai.dto;

import java.util.List;

/**
 * 听写状态的下发投影：前端渲染只靠它，信息随阶段收紧。
 *
 * <p>报词中只给当前词的拼音，words 下发空列表，未来的词不下发。
 * 最后一个词报完，finished 置位，currentPinyin 收起、words 全量放出。</p>
 *
 * <p>audioAvailable / visionAvailable 只说"配置齐没齐"，随每个投影下发，前端据此选引擎：
 * audioAvailable=true，音频当节拍器（v0.6.1），没配退回拼音 + 倒计时；
 * visionAvailable=true，完场给"拍照交卷判分"（v0.6.2），没配只留"全部存疑"一条路。</p>
 *
 * <p>results 是判分结果，交卷那一刻才有、之前恒为空列表。
 * 与 words按下标一一对齐，第 i 项就是第 i 个词的判分。</p>
 */
public record DictationView(int lessonNo, String edition, int total,
                            int currentIndex, String currentPinyin,
                            boolean finished, List<DictationWord> words,
                            boolean audioAvailable, boolean visionAvailable,
                            List<WordResult> results) {
}
