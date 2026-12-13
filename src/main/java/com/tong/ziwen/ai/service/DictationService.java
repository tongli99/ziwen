package com.tong.ziwen.ai.service;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tong.ziwen.ai.dto.DictationLogEntry;
import com.tong.ziwen.ai.dto.DictationState;
import com.tong.ziwen.ai.dto.DictationView;
import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.HanziEntry;
import com.tong.ziwen.ai.dto.MistakeEntry;
import com.tong.ziwen.ai.dto.VisionPhoto;
import com.tong.ziwen.ai.dto.WordResult;
import com.tong.ziwen.ai.dto.WordVerdict;
import com.tong.ziwen.ai.model.DictationLogRepository;
import com.tong.ziwen.ai.store.DictationStateStore;
import com.tong.ziwen.ai.tts.TtsClient;
import com.tong.ziwen.ai.tts.WavAssembler;
import com.tong.ziwen.common.exception.BizException;

import lombok.RequiredArgsConstructor;

/**
 * 听写开场与报词推进、交卷判分与家长改判：两种开场（按课听字 / 家长词表）收敛成
 * 一份条目清单，错词本勾选重听、听写记录重听也走家长词表那条口，之后页面自动推进；
 * 语音可用时读音放完即推下一个（v0.6.1），否则倒计时到点推；
 * 报完最后一个词出答案页，拍答卷交卷当场判分（v0.6.2），家长点不确定的词。
 * 听写记录（v0.6.3）：哪天、哪份词表，家长之后可以照它反复听。
 * 判分与改判的那一刻顺手结算错词本（v0.6.3）：判错入册、在册答对出错词本，
 * 存疑的等家长落定；外加错词本的查看与移出。
 */
@Service
@RequiredArgsConstructor
public class DictationService {

    /** 家长词表开场时的占位课序：不按课，进度页显示“家长词表”而不是“第0课”。 */
    private static final int NO_LESSON = 0;

    /** 每词间隔的服务端边界（毫秒）：前端给的秒数是习惯值，边界在这守，越界夹紧。 */
    private static final int MIN_INTERVAL_MILLIS = 4000;
    private static final int MAX_INTERVAL_MILLIS = 15000;

    /** 一次交卷最多几张照片：一页写不下分两页、正反四张封顶——防把十几次快照全塞进来。 */
    private static final int MAX_SUBMIT_PHOTOS = 4;

    private final HanziService hanziService;
    private final UserService userService;
    private final DictationStateStore stateStore;
    private final PinyinFiller pinyinFiller;
    private final TtsClient ttsClient;
    private final VisionService visionService;
    private final DictationJudge dictationJudge;
    private final MistakeService mistakeService;
    private final DictationLogRepository dictationLogRepository;
    private final ObjectMapper objectMapper;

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
        // 开场成功即记一条听写记录：哪天、哪份词表，占座被拒的没听、不记
        dictationLogRepository.insert(childId, lessonNo, wordsJsonOf(words));
        return viewOf(state);
    }

    /** 词快照编成 JSON 存进听写记录：重听照它原样再开一场。 */
    private String wordsJsonOf(List<DictationWord> words) {
        try {
            return objectMapper.writeValueAsString(words);
        } catch (JsonProcessingException e) {
            throw new BizException("这场词表没存进听写记录，检查一下词表再开始");
        }
    }

    /** 词快照的 JSON 解回词表：行是自己写的，解析不出（手改库）返回空表由列表过滤。 */
    private List<DictationWord> parseWords(String wordsJson) {
        try {
            return objectMapper.readValue(wordsJson,
                    new TypeReference<List<DictationWord>>() { });
        } catch (JsonProcessingException e) {
            return List.of();
        }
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
     * 判分结果一并清空：那是"这一轮"的成绩，新一轮从头再判。
     */
    public DictationView restart(long parentId, long childId) {
        userService.requireOwnedChild(parentId, childId);
        DictationState state = requireState(parentId, childId);
        state.setCurrentIndex(0);
        state.setFinished(false);
        state.getResults().clear();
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

    /**
     * 交卷判分：报完的一场，娃写好的那几页拍下来传上来（可多张，可选），逐词当场判出对/错/存疑。
     */
    public DictationView submit(long parentId, long childId, List<VisionPhoto> photos) {
        userService.requireOwnedChild(parentId, childId);
        DictationState state = requireState(parentId, childId);
        if (!state.isFinished()) {
            throw new BizException("还没报完，先让娃写完这场再交卷");
        }
        if (!state.getResults().isEmpty()) {
            throw new BizException("这场已经判过分了，要改点结果页上的对/错");
        }
        if (photos.size() > MAX_SUBMIT_PHOTOS) {
            throw new BizException("一次最多传%d张，挑写满了的页拍".formatted(MAX_SUBMIT_PHOTOS));
        }
        List<String> expectedTexts = state.getWords().stream()
                .map(DictationWord::text)
                .toList();
        List<String> recognizedTexts = visionService.recognizeAnswerSheet(
                photos, expectedTexts);
        state.setResults(dictationJudge.judge(state.getWords(), recognizedTexts));
        // 判分那一刻即结算：判错入册、在册判对出本，存疑的等家长落定——
        // 不存在“交卷后批处理”的中间态，中途放弃也已入册
        settleAll(childId, state);
        stateStore.save(parentId, childId, state);
        return viewOf(state);
    }

    /**
     * 家长改判：对着纸面点出"判错"的那个词。家长的结论独立落一列（parentVerdict）。
     * 机器判不改写，机器判了什么、家长改了什么，区分开来。
     *
     * <p>存疑的词点一下是落定，机器判了的点一下是改判，同一个口。
     * verdict 传 null 是取消改判（退回机器判）。</p>
     */
    public DictationView overrideVerdict(long parentId, long childId, int wordIndex,
                                         WordVerdict parentVerdict) {
        userService.requireOwnedChild(parentId, childId);
        DictationState state = requireState(parentId, childId);
        List<WordResult> results = state.getResults();
        if (results.isEmpty()) {
            throw new BizException("这场还没判分，先交卷");
        }
        if (wordIndex < 0 || wordIndex >= results.size()) {
            throw new BizException("词序不对，刷新页面再试");
        }
        if (parentVerdict == WordVerdict.UNCERTAIN) {
            throw new BizException("存疑是机器没认出来，家长只判对错");
        }
        WordResult previous = results.get(wordIndex);
        results.set(wordIndex, new WordResult(previous.word(), previous.recognized(),
                previous.verdict(), parentVerdict, previous.settledVerdict()));
        // 重结算跟着最终结论走：错改对入册、对改错出本；结算状态也一并归位
        settleWord(childId, state, wordIndex);
        stateStore.save(parentId, childId, state);
        return viewOf(state);
    }

    /** 交卷结算：机器给出结论的当场全结（判错入册、在册答对出本），存疑的留给家长落定时。 */
    private void settleAll(long childId, DictationState state) {
        for (int index = 0; index < state.getResults().size(); index++) {
            settleWord(childId, state, index);
        }
    }

    /**
     * 按这一个词的最终结论结算错词本：结论是错，入册刷错次；结论是对，在册的出本
     * 
     * <p>结论与上一次结算相同时不动账——家长把同一个结论再点一遍、点了又
     * 取消再点回同一个，账上都只有一笔。存疑没有结论可结算，结算状态原地
     * 留着，家长下次点对/错时才有"上次结到哪"可对照。取消改判也是一次
     * 结算机会：结论绕回机器判或存疑时按那个结论走，账跟着最终结论对齐。</p>
     */
    private void settleWord(long childId, DictationState state, int wordIndex) {
        WordResult result = state.getResults().get(wordIndex);
        WordVerdict finalVerdict = result.effectiveVerdict();
        if (finalVerdict == result.settledVerdict()) {
            return;
        }
        if (finalVerdict == WordVerdict.WRONG) {
            mistakeService.recordWrong(childId, state.getWords().get(wordIndex),
                    state.getLessonNo());
        } else if (finalVerdict == WordVerdict.CORRECT) {
            mistakeService.removeIfBooked(childId, result.word());
        }
        if (finalVerdict != WordVerdict.UNCERTAIN) {
            state.getResults().set(wordIndex, new WordResult(result.word(),
                    result.recognized(), result.verdict(), result.parentVerdict(),
                    finalVerdict));
        }
    }

    /** 错词本列表：最近错的排最前。什么时候重听永远家长定，本子只管记录，不催不扰。 */
    public List<MistakeEntry> listMistakes(long parentId, long childId) {
        userService.requireOwnedChild(parentId, childId);
        return mistakeService.list(childId);
    }

    /**
     * 听写记录列表：哪天听的是哪份词表，最近开的排最前。词快照原样带出，
     * 家长挑一条"重听"照它再开一场；解析不出词的坏行直接滤掉，不打扰家长。
     */
    public List<DictationLogEntry> listLogs(long parentId, long childId) {
        userService.requireOwnedChild(parentId, childId);
        return dictationLogRepository.findAll(childId).stream()
                .map(row -> new DictationLogEntry(row.id(), row.startedAt(),
                        row.lessonNo(), parseWords(row.words())))
                .filter(entry -> !entry.words().isEmpty())
                .toList();
    }

    /** 从错词本移出：家长对着本子点"已掌握了"。 */
    public void removeMistake(long parentId, long childId, String hanzi) {
        userService.requireOwnedChild(parentId, childId);
        mistakeService.remove(childId, hanzi);
    }

    private DictationState requireState(long parentId, long childId) {
        return stateStore.find(parentId, childId)
                .orElseThrow(() -> new BizException("还没有开始听写，先选一课或贴一份词表"));
    }

    /**
     * 状态 → 前端投影。
     * 报词阶段只给当前条目的拼音、words 下发空列表
     * 报完（finished）currentPinyin 收起、words 全量放出作答案页。
     * audioAvailable / visionAvailable 随投影带出：前端选报词引擎（音频/拼音）、
     * 选判分入口（拍照交卷 / 全部存疑）。
     * 判分结果（results）只在交卷后携带，判分前恒空。
     */
    private DictationView viewOf(DictationState state) {
        boolean finished = state.isFinished();
        boolean judged = !state.getResults().isEmpty();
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
                ttsClient.available(),
                visionService.available(),
                judged ? state.getResults() : List.of());
    }
}
