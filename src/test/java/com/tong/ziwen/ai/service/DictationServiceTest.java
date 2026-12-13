package com.tong.ziwen.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import com.tong.ziwen.ai.dto.DictationState;
import com.tong.ziwen.ai.dto.DictationLogEntry;
import com.tong.ziwen.ai.dto.DictationView;
import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.MistakeEntry;
import com.tong.ziwen.ai.dto.VisionPhoto;
import com.tong.ziwen.ai.dto.WordResult;
import com.tong.ziwen.ai.dto.WordVerdict;
import com.tong.ziwen.ai.model.HanziRepository;
import com.tong.ziwen.ai.model.DictationLogRepository;
import com.tong.ziwen.ai.model.MistakeRepository;
import com.tong.ziwen.ai.store.DictationStateStore;
import com.tong.ziwen.ai.tts.TestWavs;
import com.tong.ziwen.ai.tts.TtsClient;
import com.tong.ziwen.ai.tts.WavAssembler;
import com.tong.ziwen.common.exception.BizException;

/**
 * 听写状态机测试：生字表跑真 SQLite（仓库里同一份 schema/data），状态库换
 * 内存实现（接口与实现分离的红利），归属门禁、语音合成、视觉认答卷用替身
 * ——状态机推进、报词读音拼流、交卷判分改判都无需 Redis、无需登录、无需外部服务。
 *
 * <p>两个开场（按课听字 / 家长词表）都覆盖：前者吃生字表自带拼音，后者模拟
 * 拍照识别的真实场景——词带拼音、课序落 0；纯粘贴的词表没拼音，这正是
 * "殊途同归收敛成条目清单"设计的证据。报词推进测到完场：最后一个词的
 * next 置 finished、投影放出全量答案页。交卷判分测"机器默认、人工例外"：
 * 认出什么判什么、认不出的标存疑当场出成绩；家长改判独立一列不改写机器判；
 * 判分结果挂会话，刷新回来接着改；重复交卷被拒。</p>
 *
 * <p>错词本结算（v0.6.3）也在这里验：判分那一刻入册/出本、改判跟着最终
 * 结论重结算、结论不变不重复记账、中途放弃已在册。错词本跑真 SQLite
 * （判分结果在会话里、账在表里，两边都真才验得出"结算那一刻"）。</p>
 */
class DictationServiceTest {

    private static final long PARENT = 1L;
    private static final long CHILD = 1L;

    /** 测试内自带的内存状态库：结构与实现无关、键同生产（parentId:childId）。 */
    private static class MapDictationStateStore implements DictationStateStore {
        private final Map<String, DictationState> states = new HashMap<>();

        @Override
        public Optional<DictationState> find(long parentId, long childId) {
            return Optional.ofNullable(states.get(parentId + ":" + childId));
        }

        @Override
        public boolean saveIfAbsent(long parentId, long childId, DictationState state) {
            return states.putIfAbsent(parentId + ":" + childId, state) == null;
        }

        @Override
        public void save(long parentId, long childId, DictationState state) {
            states.put(parentId + ":" + childId, state);
        }

        @Override
        public void delete(long parentId, long childId) {
            states.remove(parentId + ":" + childId);
        }
    }

    /** 语音替身：可关（测未配置拒口）、可失败（测运行时降级），成功回固定 1 秒 wav。 */
    private static class FakeTtsClient implements TtsClient {
        private final boolean available;
        private final boolean failSynthesis;

        FakeTtsClient(boolean available, boolean failSynthesis) {
            this.available = available;
            this.failSynthesis = failSynthesis;
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public Optional<byte[]> synthesize(String text) {
            if (failSynthesis) {
                return Optional.empty();
            }
            return Optional.of(TestWavs.ofSeconds(1));
        }
    }

    private HanziService hanziService;
    private UserService userService;
    private PinyinFiller pinyinFiller;
    private VisionService visionService;
    private MistakeService mistakeService;
    private DictationLogRepository dictationLogRepository;
    private ObjectMapper objectMapper;
    private DictationService dictationService;

    @BeforeEach
    void setUpInMemorySqlite() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new ClassPathResource("schema.sql"), StandardCharsets.UTF_8));
        ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new ClassPathResource("data.sql"), StandardCharsets.UTF_8));
        JdbcTemplate jdbcTemplate =
                new JdbcTemplate(new SingleConnectionDataSource(connection, true));

        hanziService = new HanziService(new HanziRepository(jdbcTemplate));
        userService = mock(UserService.class); // 归属校验替身：门禁行为在 UserServiceTest 里测
        pinyinFiller = mock(PinyinFiller.class);
        // 拼音补全也走替身、原样透传：补全的解析防御在 PinyinFillerTest 里测，
        // 状态机测试不真发请求
        when(pinyinFiller.fillMissing(anyList()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        // 视觉替身默认"没配置"（available=false）：投影如实带出，
        // 交卷判分走"全部存疑"的降级路，状态机测试不真发请求
        visionService = mock(VisionService.class);
        // 错词本跑真 SQLite：结算的账要真的记下来才验得出（同一份 schema）
        mistakeService = new MistakeService(new MistakeRepository(jdbcTemplate));
        // 听写记录同一套真库：开场记快照、列表读回来，两边都真才验得出
        dictationLogRepository = new DictationLogRepository(jdbcTemplate);
        objectMapper = new ObjectMapper();

        dictationService = new DictationService(
                hanziService, userService, new MapDictationStateStore(),
                pinyinFiller, new FakeTtsClient(true, false),
                visionService, new DictationJudge(), mistakeService,
                dictationLogRepository, objectMapper);
    }

    @Test
    void startByLessonBuildsStateFromLesson() {
        DictationView view = dictationService.startByLesson(PARENT, CHILD, 2);

        assertThat(view.lessonNo()).isEqualTo(2);
        assertThat(view.total()).isEqualTo(14); // 第 2 课录了 14 个字
        assertThat(view.currentIndex()).isZero();
        // findByLesson 按字排序：第 2 课排在最前的是"傍"——只下发拼音，字不露
        assertThat(view.currentPinyin()).isEqualTo("bàng");
        assertThat(view.finished()).isFalse();
        // 语音替身 available=true：投影如实带出，前端据此走音频引擎
        assertThat(view.audioAvailable()).isTrue();
        // 视觉替身 available=false（没配置）：投影如实带出，前端判分入口走"全部存疑"
        assertThat(view.visionAvailable()).isFalse();
        // 没交卷不下发判分结果
        assertThat(view.results()).isEmpty();
        // 报词中未来的词不下发：words 只在报完的答案页里才有
        assertThat(view.words()).isEmpty();
    }

    @Test
    void startByLessonRejectsUnknownLesson() {
        // 生字表里没有第 9 课：开不了，报可操作的文案而不是"参数错误"
        assertThatThrownBy(() -> dictationService.startByLesson(PARENT, CHILD, 9))
                .isInstanceOf(BizException.class)
                .hasMessage("第9课还没录入生字，先在生字表里补这一课");
    }

    @Test
    void startByCustomWordsKeepsRecognizedPinyinAndDropsBlanks() {
        // 拍照识别的词表带拼音（家长确认过的）；纯粘贴的没有。粘贴时前后
        // 空白、空拼音、空项都洗掉；课序 0（前端显示"家长词表"）
        DictationView view = dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord(" 太阳 ", " tài yáng "),
                        new DictationWord("天空", null),
                        new DictationWord("", "  "),
                        new DictationWord(" 冬天 ", null)));

        assertThat(view.total()).isEqualTo(3);
        assertThat(view.lessonNo()).isZero();
        // 识别出的拼音进了状态：报词页显示的正是它
        assertThat(view.currentPinyin()).isEqualTo("tài yáng");
        assertThat(view.words()).isEmpty();
    }

    @Test
    void startCustomWordsFillsMissingPinyinBeforeEnteringStateMachine() {
        // 纯粘贴的词表没拼音：开场视图的拼音只能来自补全器的回填——
        // 补全器的输出进状态机，这就是服务层与补全器的全部接缝
        when(pinyinFiller.fillMissing(anyList()))
                .thenReturn(List.of(new DictationWord("太阳", "tài yáng")));

        DictationView view = dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", null)));

        assertThat(view.currentPinyin()).isEqualTo("tài yáng");
    }

    @Test
    void startByCustomWordsRejectsEmptyList() {
        // 全是空白项：洗完为空，报可操作的文案
        assertThatThrownBy(() -> dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord(" ", null), new DictationWord("", null))))
                .isInstanceOf(BizException.class)
                .hasMessage("词表里没有有效的词，检查一下再开始");
    }

    @Test
    void startWhileInProgressIsRejectedAndKeepsState() {
        dictationService.startByLesson(PARENT, CHILD, 2);
        dictationService.next(PARENT, CHILD);

        // 有半场听写时不许悄悄覆盖：那是娃的真实作答
        assertThatThrownBy(() -> dictationService.startByLesson(PARENT, CHILD, 2))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已经有一场听写");
        assertThatThrownBy(() -> dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", null))))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已经有一场听写");
        assertThat(dictationService.currentState(PARENT, CHILD).currentIndex()).isEqualTo(1);
    }

    @Test
    void nextAdvancesPointerThenFinishesAtLastWord() {
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", "tài yáng"),
                        new DictationWord("天空", "tiān kōng")));

        assertThat(dictationService.next(PARENT, CHILD).currentIndex()).isEqualTo(1);

        // 最后一个词的 next 不是原地踏步，而是完场：拼音收起、答案页放出全部词
        DictationView finished = dictationService.next(PARENT, CHILD);
        assertThat(finished.finished()).isTrue();
        assertThat(finished.currentPinyin()).isNull();
        assertThat(finished.words()).containsExactly(
                new DictationWord("太阳", "tài yáng"),
                new DictationWord("天空", "tiān kōng"));

        // 完场后 next 幂等：状态不动，答案页原样再下发
        assertThat(dictationService.next(PARENT, CHILD).finished()).isTrue();
        // 刷新页面（currentState）回的还是答案页
        assertThat(dictationService.currentState(PARENT, CHILD).finished()).isTrue();
    }

    @Test
    void restartReplaysSameWordsFromFirst() {
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", "tài yáng"),
                        new DictationWord("天空", "tiān kōng")));
        dictationService.next(PARENT, CHILD);
        dictationService.next(PARENT, CHILD); // 报完，在答案页上

        // 答案页上"重新听"：同一场、同一份词表，游标归零从头再报
        DictationView replay = dictationService.restart(PARENT, CHILD);
        assertThat(replay.finished()).isFalse();
        assertThat(replay.currentIndex()).isZero();
        assertThat(replay.currentPinyin()).isEqualTo("tài yáng");
        // 答案又收回去了——重听是新的一轮，不能把词表摊在屏幕上考
        assertThat(replay.words()).isEmpty();
    }

    @Test
    void finishedSessionCanBeOverwrittenByNewStart() {
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", null)));
        dictationService.next(PARENT, CHILD); // 单词表报一个就完场

        // 报完的一场不再挡新开场——对完答案接着开新一场是常态
        DictationView view = dictationService.startByLesson(PARENT, CHILD, 2);
        assertThat(view.total()).isEqualTo(14);
    }

    @Test
    void endClearsSessionBackToSetup() {
        dictationService.startByLesson(PARENT, CHILD, 2);

        dictationService.end(PARENT, CHILD);

        // 状态清掉：页面回入口，可开新一场
        assertThat(dictationService.currentState(PARENT, CHILD)).isNull();
        assertThat(dictationService.startByLesson(PARENT, CHILD, 2).total()).isEqualTo(14);
    }

    @Test
    void resumeAcrossRefresh() {
        // 验收例：页面刷新（状态只在前端就丢了）后 currentState 仍能接着报——
        // 状态一直在服务端，"恢复"只是重新取一遍投影
        dictationService.startByLesson(PARENT, CHILD, 2);
        dictationService.next(PARENT, CHILD);

        DictationView resumed = dictationService.currentState(PARENT, CHILD);
        assertThat(resumed.currentIndex()).isEqualTo(1);
        assertThat(resumed.currentPinyin()).isEqualTo("chōng/chòng");
    }

    @Test
    void nextWithoutSessionIsRejected() {
        assertThatThrownBy(() -> dictationService.next(PARENT, CHILD))
                .isInstanceOf(BizException.class)
                .hasMessage("还没有开始听写，先选一课或贴一份词表");
    }

    @Test
    void wordAudioAssemblesWordPauseWordPauseStream() {
        // 替身给 1 秒的词读音、间隔 6 秒：停顿 (6-2)/2=2 秒，单流总长正好
        // 等于间隔——"每词间隔"从页面参数变成音频数据本身的时长
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", "tài yáng"),
                        new DictationWord("天空", "tiān kōng")));

        byte[] audio = dictationService.wordAudio(PARENT, CHILD, 0, 6000);

        OptionalDouble duration = WavAssembler.durationSeconds(audio);
        assertThat(duration).isPresent();
        assertThat(duration.getAsDouble()).isEqualTo(6.0);
    }

    @Test
    void wordAudioAllowsPrefetchingLaterIndex() {
        // 读音不是答案：进行中允许预取后面的词（前端拿它盖住合成延迟），不泄题
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", null), new DictationWord("天空", null)));

        byte[] audio = dictationService.wordAudio(PARENT, CHILD, 1, 4000);

        assertThat(WavAssembler.durationSeconds(audio)).isPresent();
    }

    @Test
    void wordAudioClampsIntervalToConfiguredRange() {
        // 手拼请求给的间隔越界：服务端夹回 4 秒下限，词 1 秒 → 停顿 1 秒
        // → 总长 4 秒，不按 100 毫秒挤成一团（边界在服务端守，不信前端）
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", null)));

        byte[] audio = dictationService.wordAudio(PARENT, CHILD, 0, 100);

        assertThat(WavAssembler.durationSeconds(audio).orElseThrow()).isEqualTo(4.0);
    }

    @Test
    void wordAudioClosesAfterFinish() {
        // 报完音频口收：答案已在答案页上，不需要读音了
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", null)));
        dictationService.next(PARENT, CHILD);

        assertThatThrownBy(() -> dictationService.wordAudio(PARENT, CHILD, 0, 4000))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已报完");
    }

    @Test
    void wordAudioRejectsUnknownIndex() {
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", null)));

        assertThatThrownBy(() -> dictationService.wordAudio(PARENT, CHILD, 5, 4000))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("词序不对");
    }

    @Test
    void wordAudioWithoutTtsConfigIsRejectedAndViewSaysUnavailable() {
        // 语音没配：投影明说 audioAvailable=false（前端据此退倒计时），音频口直接拒
        DictationService noTts = new DictationService(
                hanziService, userService, new MapDictationStateStore(),
                pinyinFiller, new FakeTtsClient(false, false),
                visionService, new DictationJudge(), mistakeService,
                dictationLogRepository, objectMapper);

        DictationView view = noTts.startByLesson(PARENT, CHILD, 2);
        assertThat(view.audioAvailable()).isFalse();

        assertThatThrownBy(() -> noTts.wordAudio(PARENT, CHILD, 0, 4000))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("语音没配置");
    }

    @Test
    void wordAudioDegradesWhenSynthesisFailsAtRuntime() {
        // 配置齐了也可能当场失败（限流、网络抖动）：一样按降级文案拒口，
        // 不向上炸——前端这一词退倒计时，拼音还挂在屏上
        DictationService flaky = new DictationService(
                hanziService, userService, new MapDictationStateStore(),
                pinyinFiller, new FakeTtsClient(true, true),
                visionService, new DictationJudge(), mistakeService,
                dictationLogRepository, objectMapper);
        flaky.startByLesson(PARENT, CHILD, 2);

        assertThatThrownBy(() -> flaky.wordAudio(PARENT, CHILD, 0, 4000))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("没合成出来");
    }

    // ===== 交卷判分与家长改判（v0.6.2）：机器默认、人工例外 =====

    /** 开一场自定义词表并报到完场：交卷判分测试的前置动作。 */
    private void finishCustomSession(DictationWord... words) {
        dictationService.startByCustomWords(PARENT, CHILD, List.of(words));
        for (int i = 0; i < words.length; i++) {
            dictationService.next(PARENT, CHILD);
        }
    }

    /** 视觉替身回"全没认出来"：判分侧全部标存疑的最常见前置。 */
    private void stubAllUnknownRecognition(int wordCount) {
        String[] allUnknown = new String[wordCount];
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(Arrays.asList(allUnknown));
    }

    /** 答卷照片的最小形态：内容不进任何真实请求，替身只看张数。 */
    private static List<VisionPhoto> photosOf(int count) {
        List<VisionPhoto> photos = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            photos.add(new VisionPhoto(new byte[] {1}, "image/jpeg"));
        }
        return photos;
    }

    @Test
    void submitBeforeFinishedIsRejected() {
        dictationService.startByCustomWords(PARENT, CHILD,
                List.of(new DictationWord("太阳", null)));

        // 报词中交卷被拒：判的是娃"写完的那几页"
        assertThatThrownBy(() -> dictationService.submit(PARENT, CHILD, photosOf(1)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("还没报完");
    }

    @Test
    void submitJudgesEveryWordOnTheSpot() {
        finishCustomSession(new DictationWord("天空", null),
                new DictationWord("太阳", null),
                new DictationWord("冬天", null));
        when(visionService.available()).thenReturn(true);
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(Arrays.asList("天空", "大阳", null));

        DictationView judged = dictationService.submit(PARENT, CHILD, photosOf(2));

        // 当场全判：对/错/存疑一次出齐、成绩立出——没有"等家长确认"的队列。
        // 多张照片（一页写不下连拍两张）走同一次认卷，替身只认参数个数
        assertThat(judged.results()).extracting(WordResult::verdict)
                .containsExactly(WordVerdict.CORRECT, WordVerdict.WRONG, WordVerdict.UNCERTAIN);
        assertThat(judged.results()).extracting(WordResult::word)
                .containsExactly("天空", "太阳", "冬天");
        assertThat(judged.visionAvailable()).isTrue();
    }

    @Test
    void submitRejectsTooManyPhotos() {
        finishCustomSession(new DictationWord("天空", null));

        // 一页写不下分两页、正反四张封顶：第五张被拒，边界在服务端守
        assertThatThrownBy(() -> dictationService.submit(PARENT, CHILD, photosOf(5)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("最多传4张");
    }

    @Test
    void submitWithoutVisionMarksEverythingUncertain() {
        finishCustomSession(new DictationWord("天空", null), new DictationWord("太阳", null));
        stubAllUnknownRecognition(2);

        // 没配视觉、也没传照片：全部标存疑交家长，成绩照样出来，功能不缺
        DictationView judged = dictationService.submit(PARENT, CHILD, List.of());

        assertThat(judged.results()).extracting(WordResult::verdict)
                .containsOnly(WordVerdict.UNCERTAIN);
        assertThat(judged.visionAvailable()).isFalse();
    }

    @Test
    void duplicateSubmitIsRejected() {
        finishCustomSession(new DictationWord("天空", null));
        stubAllUnknownRecognition(1);
        dictationService.submit(PARENT, CHILD, List.of());

        // 判过的这场再交被拒：重复交卷带不来任何新信息
        assertThatThrownBy(() -> dictationService.submit(PARENT, CHILD, List.of()))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已经判过分");
    }

    @Test
    void judgedResultsAndOverridesSurviveRefresh() {
        finishCustomSession(new DictationWord("天空", null));
        stubAllUnknownRecognition(1);
        dictationService.submit(PARENT, CHILD, List.of());
        dictationService.overrideVerdict(PARENT, CHILD, 0, WordVerdict.CORRECT);

        // 判到一半关页面回来：判分结果与家长改判都挂在会话上，接着改什么都不丢
        DictationView resumed = dictationService.currentState(PARENT, CHILD);
        assertThat(resumed.results().get(0).verdict()).isEqualTo(WordVerdict.UNCERTAIN);
        assertThat(resumed.results().get(0).parentVerdict()).isEqualTo(WordVerdict.CORRECT);
    }

    @Test
    void overrideKeepsMachineVerdictUntouched() {
        finishCustomSession(new DictationWord("天空", null), new DictationWord("太阳", null));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(List.of("天空", "太阳"));
        dictationService.submit(PARENT, CHILD, List.of());

        // 机器判"对"的第 2 个词，家长对着纸面看出写错了：只点这一个
        DictationView overridden = dictationService.overrideVerdict(
                PARENT, CHILD, 1, WordVerdict.WRONG);

        // 双轨不改写：家长的结论独立一列，机器判原样留档，成绩取家长优先
        assertThat(overridden.results().get(1).parentVerdict()).isEqualTo(WordVerdict.WRONG);
        assertThat(overridden.results().get(1).verdict()).isEqualTo(WordVerdict.CORRECT);
        assertThat(overridden.results().get(1).effectiveVerdict()).isEqualTo(WordVerdict.WRONG);
        // 只动了这一个词，别人家的格子没人碰
        assertThat(overridden.results().get(0).parentVerdict()).isNull();
    }

    @Test
    void overrideCanBeCancelledBackToMachineVerdict() {
        finishCustomSession(new DictationWord("天空", null), new DictationWord("太阳", null));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(List.of("天空", "太阳"));
        dictationService.submit(PARENT, CHILD, List.of());
        dictationService.overrideVerdict(PARENT, CHILD, 0, WordVerdict.WRONG);

        // 手滑点错可以收回：verdict 传 null 取消改判，退回机器判
        DictationView cancelled = dictationService.overrideVerdict(PARENT, CHILD, 0, null);

        assertThat(cancelled.results().get(0).parentVerdict()).isNull();
        assertThat(cancelled.results().get(0).verdict()).isEqualTo(WordVerdict.CORRECT);
        assertThat(cancelled.results().get(0).effectiveVerdict()).isEqualTo(WordVerdict.CORRECT);
    }

    @Test
    void overrideRejectsBeforeSubmitUncertainAndBadIndex() {
        finishCustomSession(new DictationWord("天空", null), new DictationWord("太阳", null));

        // 没交卷先改判：没有可改的对象
        assertThatThrownBy(() -> dictationService.overrideVerdict(PARENT, CHILD, 0, WordVerdict.WRONG))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("还没判分");

        stubAllUnknownRecognition(2);
        dictationService.submit(PARENT, CHILD, List.of());

        // 存疑是机器"没认出来"的事实结论，家长只判对错，不许把词翻成"我不确定"
        assertThatThrownBy(() -> dictationService.overrideVerdict(PARENT, CHILD, 0, WordVerdict.UNCERTAIN))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("家长只判对错");
        // 词序越界：这场只有 2 个词
        assertThatThrownBy(() -> dictationService.overrideVerdict(PARENT, CHILD, 5, WordVerdict.WRONG))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("词序不对");
    }

    @Test
    void restartClearsJudgedResults() {
        finishCustomSession(new DictationWord("天空", null));
        stubAllUnknownRecognition(1);
        dictationService.submit(PARENT, CHILD, List.of());

        DictationView replay = dictationService.restart(PARENT, CHILD);

        // 重听是新一轮：上一轮的判分不再算数，报完重新交
        assertThat(replay.finished()).isFalse();
        assertThat(replay.results()).isEmpty();
    }

    // ===== 错词本结算（v0.6.3）：判分那一刻入册/推迟，改判跟着最终结论走 =====

    /** 从错词本里按词取条目，顺手断言它在册。 */
    private MistakeEntry bookedEntry(String hanzi) {
        return mistakeService.list(CHILD).stream()
                .filter(entry -> entry.hanzi().equals(hanzi))
                .findFirst()
                .orElseThrow(() -> new AssertionError(hanzi + " 不在错词本里，应该在"));
    }

    @Test
    void submitBooksWrongWordsOnTheSpotAndLeavesUncertainUnsettled() {
        finishCustomSession(new DictationWord("天空", "tiān kōng"),
                new DictationWord("太阳", "tài yáng"),
                new DictationWord("冬天", "dōng tiān"));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(Arrays.asList("天空", "大阳", null));

        dictationService.submit(PARENT, CHILD, List.of());

        // 判分那一刻结算：机器判错的当场入册，
        // 判对的没进过本子不用管，存疑的没结论、等家长落定
        List<MistakeEntry> book = mistakeService.list(CHILD);
        assertThat(book).extracting(MistakeEntry::hanzi).containsExactly("太阳");
        assertThat(bookedEntry("太阳").lessonNo()).isZero();   // 家长词表开场，课序落 0
        assertThat(bookedEntry("太阳").wrongCount()).isEqualTo(1);
    }

    @Test
    void correctAnswerOnLaterRoundUnbooksTheWord() {
        finishCustomSession(new DictationWord("太阳", "tài yáng"));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(Arrays.asList("大阳"));   // 第一场写错：入册
        dictationService.submit(PARENT, CHILD, List.of());

        dictationService.end(PARENT, CHILD);   // 对完答案，开新的一场
        finishCustomSession(new DictationWord("太阳", "tài yáng"));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(List.of("太阳"));   // 重听这场写对了
        dictationService.submit(PARENT, CHILD, List.of());

        // 在册的答对即出本：刚考对了就是过关证据，本子不再留它
        assertThat(mistakeService.list(CHILD)).isEmpty();
    }

    @Test
    void overrideResettlesTowardsFinalVerdict() {
        finishCustomSession(new DictationWord("天空", "tiān kōng"),
                new DictationWord("太阳", "tài yáng"),
                new DictationWord("冬天", "dōng tiān"));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(Arrays.asList("天空", "太阳", null));
        dictationService.submit(PARENT, CHILD, List.of());

        // 对改错：机器判对、家长对着纸面看出写错了——入册
        dictationService.overrideVerdict(PARENT, CHILD, 1, WordVerdict.WRONG);
        assertThat(bookedEntry("太阳").wrongCount()).isEqualTo(1);

        // 存疑落定：机器没认出来、家长点了错——入册
        dictationService.overrideVerdict(PARENT, CHILD, 2, WordVerdict.WRONG);
        // 错改对：家长再看一眼，“冬天”其实写对了——出本
        dictationService.overrideVerdict(PARENT, CHILD, 2, WordVerdict.CORRECT);

        assertThat(mistakeService.list(CHILD)).extracting(MistakeEntry::hanzi)
                .containsExactly("太阳");
        // 判对又没被家长动过的“天空”：从没错过，始终不在册
    }

    @Test
    void parentReaffirmingMachineWrongDoesNotDoubleBook() {
        finishCustomSession(new DictationWord("太阳", null));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(Arrays.asList("大阳"));
        dictationService.submit(PARENT, CHILD, List.of());   // 机器判错：已入册

        // 家长又点了一遍"错"（结论没变）：不重复记账
        dictationService.overrideVerdict(PARENT, CHILD, 0, WordVerdict.WRONG);

        assertThat(bookedEntry("太阳").wrongCount()).isEqualTo(1);
    }

    @Test
    void cancelledThenRepeatedVerdictDoesNotSettleTwice() {
        finishCustomSession(new DictationWord("冬天", null));
        stubAllUnknownRecognition(1);   // 机器没认出来：存疑，先不动账
        dictationService.submit(PARENT, CHILD, List.of());
        assertThat(mistakeService.list(CHILD)).isEmpty();

        dictationService.overrideVerdict(PARENT, CHILD, 0, WordVerdict.WRONG);   // 落定：入册
        dictationService.overrideVerdict(PARENT, CHILD, 0, null);               // 取消：存疑没有账可退
        dictationService.overrideVerdict(PARENT, CHILD, 0, WordVerdict.WRONG);  // 再点错：结论没变

        // 绕了一圈回到同一结论：账上仍然只有一笔
        MistakeEntry entry = bookedEntry("冬天");
        assertThat(entry.wrongCount()).isEqualTo(1);
    }

    @Test
    void bookedWordsSurviveRestartAndAbort() {
        // 验收例：判错入册后重听、中途结束这场——已判错的词已在册，
        // 结算发生在判分那一刻，不跟着会话走
        finishCustomSession(new DictationWord("太阳", null));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(Arrays.asList("大阳"));
        dictationService.submit(PARENT, CHILD, List.of());

        dictationService.restart(PARENT, CHILD);
        dictationService.end(PARENT, CHILD);   // "中途结束"背后就是清状态

        assertThat(mistakeService.list(CHILD)).hasSize(1);
    }

    @Test
    void wrongAgainAfterRestartAccumulates() {
        finishCustomSession(new DictationWord("太阳", null));
        when(visionService.recognizeAnswerSheet(anyList(), anyList()))
                .thenReturn(Arrays.asList("大阳"));
        dictationService.submit(PARENT, CHILD, List.of());

        // 重听再判：新一轮的结算状态从"还没结算"重新起步，真的又错一次就再记一笔
        dictationService.restart(PARENT, CHILD);
        dictationService.next(PARENT, CHILD);   // 单词表报一个就完场
        dictationService.submit(PARENT, CHILD, List.of());

        assertThat(bookedEntry("太阳").wrongCount()).isEqualTo(2);
    }

    // ===== 听写记录（v0.6.3）：哪天听的是哪份词表，家长照它反复听 =====

    @Test
    void sessionStartLogsTheSnapshotWithPinyin() {
        dictationService.startByLesson(PARENT, CHILD, 2);

        List<DictationLogEntry> logs = dictationService.listLogs(PARENT, CHILD);
        // 按课开场记一条：哪天、第几课、那一场的词快照（连拼音一起）
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).startedAt()).startsWith(LocalDate.now().toString());
        assertThat(logs.get(0).lessonNo()).isEqualTo(2);
        assertThat(logs.get(0).words()).hasSize(14);   // 第 2 课录了 14 个字
        assertThat(logs.get(0).words().get(0).pinyin()).isNotBlank();
    }

    @Test
    void logsListMostRecentSessionFirst() {
        finishCustomSession(new DictationWord("太阳", "tài yáng"));
        dictationService.end(PARENT, CHILD);
        dictationService.startByLesson(PARENT, CHILD, 2);

        List<DictationLogEntry> logs = dictationService.listLogs(PARENT, CHILD);
        assertThat(logs).hasSize(2);
        assertThat(logs.get(0).lessonNo()).isEqualTo(2);   // 后开的排最前
        assertThat(logs.get(1).lessonNo()).isZero();        // 家长词表开场课序落 0
        assertThat(logs.get(1).words()).extracting(DictationWord::text)
                .containsExactly("太阳");
    }
}
