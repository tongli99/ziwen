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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import com.tong.ziwen.ai.dto.DictationState;
import com.tong.ziwen.ai.dto.DictationView;
import com.tong.ziwen.ai.dto.DictationWord;
import com.tong.ziwen.ai.dto.VisionPhoto;
import com.tong.ziwen.ai.dto.WordResult;
import com.tong.ziwen.ai.dto.WordVerdict;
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

        hanziService = new HanziService(jdbcTemplate);
        userService = mock(UserService.class); // 归属校验替身：门禁行为在 UserServiceTest 里测
        pinyinFiller = mock(PinyinFiller.class);
        // 拼音补全也走替身、原样透传：补全的解析防御在 PinyinFillerTest 里测，
        // 状态机测试不真发请求
        when(pinyinFiller.fillMissing(anyList()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        // 视觉替身默认"没配置"（available=false）：投影如实带出，
        // 交卷判分走"全部存疑"的降级路，状态机测试不真发请求
        visionService = mock(VisionService.class);

        dictationService = new DictationService(
                hanziService, userService, new MapDictationStateStore(),
                pinyinFiller, new FakeTtsClient(true, false),
                visionService, new DictationJudge());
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
                visionService, new DictationJudge());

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
                visionService, new DictationJudge());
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
}
