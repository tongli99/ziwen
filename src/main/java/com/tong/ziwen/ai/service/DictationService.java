package com.tong.ziwen.ai.service;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.tong.ziwen.ai.dto.DictationState;
import com.tong.ziwen.ai.dto.DictationView;
import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.HanziEntry;
import com.tong.ziwen.ai.store.DictationStateStore;
import com.tong.ziwen.ai.tts.TtsClient;
import com.tong.ziwen.ai.tts.WavAssembler;
import com.tong.ziwen.common.exception.BizException;

import lombok.RequiredArgsConstructor;

/**
 * 听写开场与报词推进：两种开场收敛成一份条目清单，之后页面自动推进。
 * 语音可用时读音放完即推下一个（v0.6.1），否则倒计时到点推；
 * 报完最后一个词出答案页，"重新听"同一份词表从头再来一轮。
 */
@Service
@RequiredArgsConstructor
public class DictationService {

    /** 家长词表开场时的占位课序：不按课，进度页显示"家长词表"而不是"第0课"。 */
    private static final int NO_LESSON = 0;

    /** 每词间隔的服务端边界（毫秒）：前端给的秒数是习惯值，边界在这守，越界夹紧。 */
    private static final int MIN_INTERVAL_MILLIS = 4000;
    private static final int MAX_INTERVAL_MILLIS = 15000;

    private final HanziService hanziService;
    private final UserService userService;
    private final DictationStateStore stateStore;
    private final PinyinFiller pinyinFiller;
    private final TtsClient ttsClient;

    /**
     * 按课听字：从生字表取该课全部生字建条目（带拼音）。
     *
     * <p>条目顺序即生字表查询顺序（生字表没有课本原始顺序这一列，按字排序得到稳定顺序）</p>
     */
    public DictationView startByLesson(long parentId, long childId, int lessonNo) {
        userService.requireOwnedChild(parentId, childId);
        List<HanziEntry> entries = hanziService.findByLesson(lessonNo);
        if (entries.isEmpty()) {
            throw new BizException("第%d课还没录入生字，先在生字表里补这一课"
                    .formatted(lessonNo));
        }
        List<DictationWord> words = entries.stream()
                .map(entry -> new DictationWord(entry.hanzi(), entry.pinyin()))
                .toList();
        return newSession(parentId, childId, lessonNo, entries.get(0).edition(), words);
    }

    /**
     * 按词表听写：如学校发的听写单。
     *
     * <p>词序即报词顺序。拼音优先用拍照识别带的；缺的（纯粘贴、识别没认出拼音、家长自己加的词）开场前交给对话模型补齐。</p>
     */
    public DictationView startByCustomWords(long parentId, long childId, List<DictationWord> words) {
        userService.requireOwnedChild(parentId, childId);
        List<DictationWord> cleaned = words.stream()
                .map(word -> new DictationWord(
                        word.text() == null ? "" : word.text().strip(),
                        cleanPinyin(word.pinyin())))
                .filter(word -> !word.text().isEmpty())
                .toList();
        if (cleaned.isEmpty()) {
            throw new BizException("词表里没有有效的词，检查一下再开始");
        }
        return newSession(parentId, childId, NO_LESSON, "", pinyinFiller.fillMissing(cleaned));
    }

    /** 拼音可空字段清洗：null/全空白归一成 null */
    private static String cleanPinyin(String pinyin) {
        if (pinyin == null) {
            return null;
        }
        String cleaned = pinyin.strip();
        return cleaned.isEmpty() ? null : cleaned;
    }

    /**
     * 两个开场共用的开场闸与状态初始化：先原子地"占座"，落不进去（key 已被占用）再看清是谁占的。
     * 进行中的一场不许覆盖，已报完的不算数了，接着开新一场。
     */
    private DictationView newSession(long parentId, long childId, int lessonNo,
                                     String edition, List<DictationWord> words) {
        DictationState state = new DictationState();
        state.setLessonNo(lessonNo);
        state.setEdition(edition);
        state.setWords(words);
        state.setCurrentIndex(0);
        state.setFinished(false);
        if (!stateStore.saveIfAbsent(parentId, childId, state)) {
            Optional<DictationState> existing = stateStore.find(parentId, childId);
            // 半场听写不许悄悄覆盖，那是娃的真实作答。find 对损坏状态返回
            // empty（当作没有听写），正好让占着座的坏数据被新一场覆盖掉，自愈
            if (existing.isPresent() && !existing.get().isFinished()) {
                throw new BizException("这个娃名下已经有一场听写，同时只能有一场");
            }
            stateStore.save(parentId, childId, state);
        }
        return viewOf(state);
    }

    /** 当前状态投影：没有听写（没开始过 / 已结束清掉）返回 null，前端据此渲染入口页。 */
    public DictationView currentState(long parentId, long childId) {
        userService.requireOwnedChild(parentId, childId);
        return stateStore.find(parentId, childId).map(this::viewOf).orElse(null);
    }

    /**
     * 报下一个条目：页面倒计时到点自动调它，家长不再手点。
     * 还没到最后一个，游标 +1；已是最后一个，这场报完：finished 置位，
     * 投影随之放出全量答案页。已完场再调不动状态（幂等），答案页原样再下发。
     */
    public DictationView next(long parentId, long childId) {
        userService.requireOwnedChild(parentId, childId);
        DictationState state = requireState(parentId, childId);
        if (!state.isFinished()) {
            if (state.getCurrentIndex() < state.getWords().size() - 1) {
                state.setCurrentIndex(state.getCurrentIndex() + 1);
            } else {
                state.setFinished(true);
            }
            stateStore.save(parentId, childId, state);
        }
        return viewOf(state);
    }

    /**
     * 重新听一遍：同一场、同一份词表，游标归零从头再报。
     * 答案页上"重新听"按钮的背后。娃没跟上的这场，紧接着原样再来一轮。
     */
    public DictationView restart(long parentId, long childId) {
        userService.requireOwnedChild(parentId, childId);
        DictationState state = requireState(parentId, childId);
        state.setCurrentIndex(0);
        state.setFinished(false);
        stateStore.save(parentId, childId, state);
        return viewOf(state);
    }

    /**
     * 结束这场：状态清掉，入口页可开新一场。
     */
    public void end(long parentId, long childId) {
        userService.requireOwnedChild(parentId, childId);
        stateStore.delete(parentId, childId);
    }

    /**
     * 第 index 个词的报词读音：一条"词、停顿、词、停顿"的完整 wav，
     * 停顿按每词间隔烘焙进采样数据，前端放完即推下一个词。
     *
     * <p>读音不是答案：进行中允许预取任何一个词（下一词的合成延迟被
     * 当前词的播放时间盖住，词与词之间不空拍）；报完（finished）后
     * 音频口随之关闭——答案已在答案页上，不需要它了。合成文本只取自
     * 状态机里家长确认过的词表，这个口不是开放 TTS 代理。</p>
     *
     * <p>语音未配置、合成失败、wav 拼不上，一律 BizException：音频口
     * 200 + code 非 0 的 JSON，前端按 Content-Type 认出降级，用拼音显示在屏上。</p>
     */
    public byte[] wordAudio(long parentId, long childId, int index, int intervalMillis) {
        userService.requireOwnedChild(parentId, childId);
        DictationState state = requireState(parentId, childId);
        if (state.isFinished()) {
            throw new BizException("听写已报完，读音口已收，对着答案页核对");
        }
        if (index < 0 || index >= state.getWords().size()) {
            throw new BizException("词序不对，刷新页面再试");
        }
        if (!ttsClient.available()) {
            throw new BizException("语音没配置，家长照拼音念");
        }
        int interval = (int) Math.clamp(
                intervalMillis, MIN_INTERVAL_MILLIS, MAX_INTERVAL_MILLIS);
        String word = state.getWords().get(index).text();
        byte[] audio = ttsClient.synthesize(word)
                .flatMap(wav -> WavAssembler.assemble(wav, interval))
                .orElseThrow(() -> new BizException("这个词的读音没合成出来，家长照拼音念"));
        return audio;
    }

    private DictationState requireState(long parentId, long childId) {
        return stateStore.find(parentId, childId)
                .orElseThrow(() -> new BizException("还没有开始听写，先选一课或贴一份词表"));
    }

    /**
     * 状态 → 前端投影。
     * 报词阶段只给当前条目的拼音、words 下发空列表
     * 报完（finished）currentPinyin 收起、words 全量放出作答案页。
     * audioAvailable 随投影带出：前端选报词引擎（音频/拼音）。
     */
    private DictationView viewOf(DictationState state) {
        boolean finished = state.isFinished();
        String currentPinyin = finished ? null
                : state.getWords().get(state.getCurrentIndex()).pinyin();
        return new DictationView(
                state.getLessonNo(),
                state.getEdition(),
                state.getWords().size(),
                state.getCurrentIndex(),
                currentPinyin,
                finished,
                finished ? state.getWords() : List.of(),
                ttsClient.available());
    }
}
